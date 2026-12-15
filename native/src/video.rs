// DisplayService control stays on RemoteXPC. RTP and feedback use the private
// USB/Wi-Fi tunnel. Only complete Annex B access units cross JNI.
use super::*;
use idevice::{
    core_device::{CoreDeviceServiceClient, display_stream::*},
    tcp::handle::UdpSocketHandle,
};
use std::sync::{
    Mutex as BlockingMutex,
    mpsc::{Receiver, SyncSender, TrySendError, sync_channel},
};
use tokio::sync::oneshot;
use uuid::Uuid;

struct Video {
    owner: String,
    frames: Receiver<Vec<u8>>,
    stop: oneshot::Sender<()>,
}
static VIDEO: BlockingMutex<Option<Video>> = BlockingMutex::new(None);

pub fn stop(owner: &str) {
    if let Ok(mut slot) = VIDEO.lock() {
        if slot.as_ref().is_some_and(|v| v.owner == owner) {
            if let Some(v) = slot.take() {
                let _ = v.stop.send(());
            }
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_dev_idev_Link_nextFrame(
    mut env: JNIEnv,
    _obj: JObject,
    owner: JString,
) -> jni::sys::jbyteArray {
    let Ok(owner) = env.get_string(&owner) else {
        return std::ptr::null_mut();
    };
    let key: String = owner.into();
    let data = {
        let Ok(slot) = VIDEO.lock() else {
            return std::ptr::null_mut();
        };
        let Some(stream) = slot.as_ref().filter(|v| v.owner == key) else {
            return std::ptr::null_mut();
        };
        match stream.frames.recv_timeout(Duration::from_millis(12)) {
            Ok(data) => data,
            Err(std::sync::mpsc::RecvTimeoutError::Timeout) => vec![],
            Err(_) => return std::ptr::null_mut(),
        }
    };
    env.byte_array_from_slice(&data)
        .map(|a| a.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

async fn display_id(t: &mut Tunnel) -> Option<i64> {
    let port = t.rsd.services.get("com.apple.coredevice.deviceinfo")?.port;
    let mut info = CoreDeviceServiceClient::new(t.handle.connect(port).await.ok()?)
        .await
        .ok()?;
    let result = info
        .invoke_with_plist(
            "com.apple.coredevice.feature.getdisplayinfo",
            plist::Dictionary::new(),
        )
        .await
        .ok()?;
    let panels = result.as_dictionary()?.get("displays")?.as_array()?;
    panels
        .iter()
        .filter_map(|v| v.as_dictionary())
        .find(|d| {
            d.get("external").and_then(|v| v.as_boolean()) != Some(true)
                && d.get("active").and_then(|v| v.as_boolean()) == Some(true)
        })?
        .get("displayId")?
        .as_signed_integer()
}

pub async fn start(t: &mut Tunnel, owner: &str) -> ResultBox<Value> {
    stop(owner);
    let panel = timeout(Duration::from_secs(2), display_id(t))
        .await
        .ok()
        .flatten()
        .unwrap_or(1);
    let local = t.handle.host_ip().to_string();
    let peer = t.handle.peer_ip().to_string();
    let udp = t.handle.bind_udp(0).await?;
    if !t
        .rsd
        .services
        .contains_key("com.apple.coredevice.displayservice")
    {
        return Err(format!(
            "DisplayService unavailable among {} services, {} CoreDevice entries",
            t.rsd.services.len(),
            t.rsd
                .services
                .keys()
                .filter(|n| n.contains("coredevice"))
                .count()
        )
        .into());
    }
    let mut service = DisplayServiceClient::connect_rsd(&mut t.handle, &mut t.rsd).await?;
    let session = Uuid::new_v4();
    let ssrc = Uuid::new_v4().as_u128() as u32;
    let info = CallInfoBlob {
        call_id: Uuid::new_v4().as_u128() as u32,
        client_version: 1,
        device_type: "Mac15,9".to_string(),
        framework_version: "2205.3.1".into(),
        os_version: "25F80".into(),
        device_name: Some("iDevTools".into()),
        audio_device_uid: None,
    };
    let offer = build_screen_video_offer(&Uuid::new_v4().to_string().to_uppercase(), &info, ssrc)?;
    let mut params = build_start_video_parameters(
        &local,
        udp.local_port(),
        &peer,
        0,
        offer,
        140,
        panel,
        session,
    );
    params.shift_remove("senderPort");
    let answer = service.start_media_stream(params).await?;
    let cfg = answer
        .as_dictionary()
        .and_then(|d| d.get("connection"))
        .and_then(|v| v.as_dictionary())
        .and_then(|d| d.get("streamConfig"))
        .and_then(|v| v.as_dictionary());
    let field = |key: &str| {
        cfg.and_then(|d| d.get(key))
            .and_then(|v| v.as_unsigned_integer())
            .unwrap_or_default()
    };
    let port = field("SourcePort") as u16;
    let source = field("LocalSSRC") as u32;
    let (tx, frames) = sync_channel(4);
    let (stop, mut rx) = oneshot::channel();
    *VIDEO.lock().map_err(|_| "Display unavailable")? = Some(Video {
        owner: owner.to_string(),
        frames,
        stop,
    });
    tokio::spawn(async move {
        tokio::select! {
            _=&mut rx=>{},
            _=receive(udp,tx,ssrc,port,source)=>{}
        }
        let _ = timeout(Duration::from_secs(2), service.stop_media_stream()).await;
    });
    Ok(json!("Connected to DisplayService"))
}

async fn receive(
    udp: UdpSocketHandle,
    tx: SyncSender<Vec<u8>>,
    ssrc: u32,
    mut port: u16,
    mut source: u32,
) -> std::io::Result<()> {
    let mut dep = HevcDepacketizer::new();
    let mut feedback = tokio::time::interval(Duration::from_millis(750));
    let mut need_key = true;
    let mut fir = 1u8;
    let mut last = None::<u16>;
    let mut highest = 0u32;
    let mut time = None;
    loop {
        tokio::select! {
            _=feedback.tick()=>{
                if port==0{continue}
                let report=ReportBlock{source_ssrc:source,fraction_lost:0,cumulative_lost:0,highest_seq:highest,jitter:0,lsr:0,dlsr:0};
                let data=if need_key{
                    fir=fir.wrapping_add(1);
                    build_keyframe_request(ssrc,"iDevTools",source,&[report],fir)
                }else{build_liveness(ssrc,"iDevTools",&[report])};
                udp.send_to(port,data).await?;
            }
            packet=udp.recv()=>{
                let dg=packet?;
                if is_rtcp(&dg.data){continue}
                let Some(r)=RtpPacket::parse(&dg.data)else{continue};
                if r.payload_type<96 || r.payload.len()<2{continue}
                port=dg.source_port;source=r.ssrc;
                if let Some(prev)=last{
                    let delta=r.sequence_number.wrapping_sub(prev);
                    if delta==0 || delta>32767{continue}
                    highest=highest.wrapping_add(delta as u32);
                    if delta>1{need_key=true;dep=HevcDepacketizer::new();}
                }else{highest=r.sequence_number.into()}
                last=Some(r.sequence_number);
                if time!=Some(r.timestamp) {
                    if time.is_some(){let _=dep.take_output();}
                    time=Some(r.timestamp);
                }
                dep.push(r.sequence_number,r.timestamp,r.payload);
                if !r.marker{continue}
                let data=dep.take_output();
                if data.is_empty(){continue}
                if need_key{
                    if !dep.has_parameter_sets() || !data.windows(5).any(|w|w[..4]==[0,0,0,1] && (16..=23).contains(&((w[4]>>1)&63))){continue}
                    need_key=false
                }
                match tx.try_send(data){
                    Err(TrySendError::Disconnected(_))=>break,
                    Err(TrySendError::Full(_))=>{need_key=true;udp.send_to(port,build_pli(ssrc,source)).await?;},
                    Ok(())=>udp.send_to(port,build_frame_ack(ssrc,r.timestamp)).await?
                }
            }
        }
    }
    Ok(())
}
