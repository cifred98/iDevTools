use super::{IdeviceError, ResultBox, Server};
use idevice::dvt::message::AuxValue;
use tokio::sync::{mpsc, oneshot};

struct Update {
    point: Option<[f64; 2]>,
    reply: oneshot::Sender<Result<(), IdeviceError>>,
}

// The channel borrows its server. Keep both in one task for the tunnel lifetime,
// including idle time between joystick gestures and while a route is paused.
pub struct Session {
    tx: mpsc::Sender<Update>,
    task: tokio::task::JoinHandle<()>,
}

impl Session {
    pub async fn open(mut server: Server) -> ResultBox<Self> {
        let (tx, mut rx) = mpsc::channel::<Update>(1);
        let (ready, opened) = oneshot::channel();
        let task = tokio::spawn(async move {
            let mut channel = match server
                .make_channel("com.apple.instruments.server.services.LocationSimulation")
                .await
            {
                Ok(channel) => channel,
                Err(e) => {
                    let _ = ready.send(Err(e));
                    return;
                }
            };
            let _ = ready.send(Ok(()));
            while let Some(update) = rx.recv().await {
                let (method, args) = match update.point {
                    Some(coords) => (
                        "simulateLocationWithLatitude:longitude:",
                        Some(coords.into_iter().map(AuxValue::archived_value).collect()),
                    ),
                    None => ("stopLocationSimulation", None),
                };
                let result = async {
                    channel.call_method(Some(method), args, true).await?;
                    let reply = channel.read_message().await?;
                    if let Some(value) = reply.data {
                        if value.as_boolean() != Some(true) {
                            return Err(IdeviceError::UnexpectedResponse(
                                "Location request rejected by iPhone".into(),
                            ));
                        }
                    }
                    Ok(())
                }
                .await;
                let _ = update.reply.send(result);
            }
        });
        let session = Self { tx, task };
        opened.await??;
        Ok(session)
    }

    pub async fn send(&self, point: Option<[f64; 2]>) -> ResultBox<()> {
        let (reply, result) = oneshot::channel();
        self.tx
            .send(Update { point, reply })
            .await
            .map_err(|_| IdeviceError::NoEstablishedConnection)?;
        result
            .await
            .map_err(|_| IdeviceError::NoEstablishedConnection)??;
        Ok(())
    }
}

impl Drop for Session {
    fn drop(&mut self) {
        self.task.abort();
    }
}
