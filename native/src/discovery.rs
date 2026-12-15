use super::*;
use idevice::rsd::{RsdHandshake, RsdService};
use plist::Value as P;

use idevice::xpc::{Dictionary, XPCMessage, XPCObject};
use tokio::io::{AsyncReadExt, AsyncWriteExt};

fn frame(out: &mut Vec<u8>, kind: u8, flags: u8, stream: u32, payload: &[u8]) {
    out.extend_from_slice(&(payload.len() as u32).to_be_bytes()[1..]);
    out.extend_from_slice(&[kind, flags]);
    out.extend_from_slice(&stream.to_be_bytes());
    out.extend_from_slice(payload);
}

// RSD expects both HTTP/2 channels to be open before the root terminator,
// followed by the reply-channel handshake. The empty wrappers have ID zero.
fn greeting(host: uuid::Uuid) -> ResultBox<Vec<u8>> {
    let mut bytes = b"PRI * HTTP/2.0\r\n\r\nSM\r\n\r\n".to_vec();
    frame(
        &mut bytes,
        4,
        0,
        0,
        &[0, 3, 0, 0, 0, 100, 0, 4, 0, 16, 0, 0],
    );
    frame(&mut bytes, 8, 0, 0, &983041u32.to_be_bytes());
    frame(&mut bytes, 1, 4, 1, &[]);
    let wrapper = |flags, message, id| {
        XPCMessage {
            flags,
            message,
            message_id: Some(id),
        }
        .encode(id)
    };
    frame(
        &mut bytes,
        0,
        0,
        1,
        &wrapper(1, Some(XPCObject::Dictionary(Dictionary::new())), 0)?,
    );
    frame(&mut bytes, 1, 4, 3, &[]);
    frame(&mut bytes, 0, 0, 1, &wrapper(0x201, None, 0)?);
    frame(&mut bytes, 0, 0, 3, &wrapper(0x400001, None, 0)?);
    let hello = idevice::xpc!({
        "MessageType":"Handshake",
        "MessagingProtocolVersion":7u64,
        "UUID":host,
        "Properties":{"RemoteXPCVersionFlags":0x0100000000000006u64,"SensitivePropertiesVisible":true},
        "Services":XPCObject::Dictionary(Dictionary::new())
    });
    frame(&mut bytes, 0, 0, 1, &wrapper(0x101, Some(hello), 1)?);
    Ok(bytes)
}
pub async fn discover(stream: &mut impl ReadWrite, host: uuid::Uuid) -> ResultBox<RsdHandshake> {
    stream.write_all(&greeting(host)?).await?;
    let mut buffer = Vec::new();
    loop {
        let mut header = [0; 9];
        stream.read_exact(&mut header).await?;
        let len = u32::from_be_bytes([0, header[0], header[1], header[2]]) as usize;
        if len > 1048576 {
            return Err("RSD frame too large".into());
        }
        let mut bytes = vec![0; len];
        stream.read_exact(&mut bytes).await?;
        match header[3] {
            4 if header[4] & 1 == 0 => stream.write_all(&[0, 0, 0, 4, 1, 0, 0, 0, 0]).await?,
            7 | 3 => return Err("Service directory disconnected".into()),
            0 if header[5..] == [0, 0, 0, 1] => {
                buffer.extend_from_slice(&bytes);
                while buffer.len() >= 24 {
                    let n = u64::from_le_bytes(buffer[8..16].try_into()?) as usize;
                    if n > 1048576 {
                        return Err("Invalid directory size".into());
                    }
                    if buffer.len() < n + 24 {
                        break;
                    }
                    let message = XPCMessage::decode(&buffer[..n + 24])?;
                    buffer.drain(..n + 24);
                    if let Some(obj) = message.message {
                        let value = obj.to_plist();
                        if value
                            .as_dictionary()
                            .is_some_and(|d| d.contains_key("Services"))
                        {
                            return parse(value);
                        }
                    }
                }
            }
            _ => {}
        }
    }
}

// New CoreDevice entries may omit Entitlement, or use a numeric port.
// Retain the advertised endpoint and let the device enforce service authorization.
fn parse(data: P) -> ResultBox<RsdHandshake> {
    let root = data.as_dictionary().ok_or("Malformed service directory")?;
    let entries = root
        .get("Services")
        .and_then(P::as_dictionary)
        .ok_or("Missing service directory")?;
    let mut services = std::collections::HashMap::new();
    for (name, raw) in entries {
        let Some(d) = raw.as_dictionary() else {
            continue;
        };
        let Some(port) = d
            .get("Port")
            .and_then(|p| {
                p.as_string()
                    .and_then(|s| s.parse::<u16>().ok())
                    .or_else(|| p.as_unsigned_integer().and_then(|n| u16::try_from(n).ok()))
            })
            .filter(|n| *n != 0)
        else {
            continue;
        };
        let field = |k: &str| {
            d.get("Properties")
                .and_then(P::as_dictionary)
                .and_then(|p| p.get(k))
        };
        services.insert(
            name.clone(),
            RsdService {
                port,
                entitlement: d
                    .get("Entitlement")
                    .and_then(P::as_string)
                    .unwrap_or_default()
                    .into(),
                uses_remote_xpc: field("UsesRemoteXPC")
                    .and_then(P::as_boolean)
                    .unwrap_or(false),
                service_version: field("ServiceVersion").and_then(P::as_signed_integer),
                features: field("Features").and_then(P::as_array).map(|a| {
                    a.iter()
                        .filter_map(P::as_string)
                        .map(String::from)
                        .collect()
                }),
            },
        );
    }
    Ok(RsdHandshake {
        uuid: root
            .get("UUID")
            .and_then(P::as_string)
            .ok_or("No device UUID")?
            .into(),
        protocol_version: root
            .get("MessagingProtocolVersion")
            .and_then(P::as_unsigned_integer)
            .ok_or("No service version")? as usize,
        properties: root
            .get("Properties")
            .and_then(P::as_dictionary)
            .ok_or("Missing device properties")?
            .clone()
            .into_iter()
            .collect(),
        services,
    })
}
