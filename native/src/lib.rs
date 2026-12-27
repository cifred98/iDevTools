mod archive;
mod backup;
mod discovery;
mod location;
mod transfer;
mod video;
use base64::{engine::general_purpose::STANDARD as B64, Engine};
use idevice::{
    core_device::hid::*,
    diagnostics_relay::DiagnosticsRelayClient as Diagnostics,
    dvt::{
        device_info::DeviceInfoClient,
        process_control::ProcessControlClient, remote_server::RemoteServerClient,
        screenshot::ScreenshotClient, sysmontap::*,
    },
    lockdown::LockdownClient,
    pairing_file::PairingFile,
    provider::IdeviceProvider,
    Idevice, IdeviceError, IdeviceService, ReadWrite, RsdService,
};
use jni::{
    objects::{GlobalRef, JObject, JString},
    sys::jstring,
    JNIEnv, JavaVM,
};
use serde_json::{json, Value};
use std::{
    future::Future,
    os::fd::FromRawFd,
    pin::Pin,
    sync::{atomic::{AtomicU8, Ordering}, Arc, Mutex as StdMutex, OnceLock},
    time::{Duration, Instant},
};
use tokio::{sync::Mutex, time::timeout};
type ResultBox<T> = Result<T, Box<dyn std::error::Error>>;
type Pending<T> = Pin<Box<dyn Future<Output = Result<T, IdeviceError>> + Send>>;

#[derive(Debug)]
struct IdentityMismatch;
impl std::fmt::Display for IdentityMismatch {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str("Different iPhone detected")
    }
}
impl std::error::Error for IdentityMismatch {}

// Per-command diagnostics: transport metadata only, never protocol payloads or pairing data.
#[derive(Clone)]
struct ConnectionTrace {
    started: Instant,
    data: Arc<StdMutex<TraceData>>,
}
struct TraceData {
    stage: &'static str,
    endpoint: Option<String>,
    local_endpoint: Option<String>,
    heartbeat: &'static str,
}
impl ConnectionTrace {
    fn new() -> Self {
        Self {
            started: Instant::now(),
            data: Arc::new(StdMutex::new(TraceData {
                stage: "request", endpoint: None, local_endpoint: None,
                heartbeat: "not-checked",
            })),
        }
    }
    fn stage(&self, stage: &'static str) {
        self.data.lock().unwrap_or_else(|e| e.into_inner()).stage = stage;
    }
    fn connecting(&self, address: &str, port: u16) {
        let mut d = self.data.lock().unwrap_or_else(|e| e.into_inner());
        d.stage = if address.is_empty() { "usb-connect" }
            else if port == LockdownClient::LOCKDOWND_PORT { "lockdown-tcp-connect" }
            else { "service-tcp-connect" };
        d.endpoint = Some(if address.is_empty() { format!("USB service {port}") }
                          else { format!("{address}:{port}") });
        d.local_endpoint = None;
    }
    fn connected(&self, local: Option<String>, port: u16) {
        let mut d = self.data.lock().unwrap_or_else(|e| e.into_inner());
        d.local_endpoint = local;
        d.stage = if port == LockdownClient::LOCKDOWND_PORT { "lockdown-session" }
                  else { "service-handshake" };
    }
    fn heartbeat(&self, status: &'static str) {
        self.data.lock().unwrap_or_else(|e| e.into_inner()).heartbeat = status;
    }
    fn snapshot(&self, outcome: &'static str) -> Value {
        let d = self.data.lock().unwrap_or_else(|e| e.into_inner());
        json!({"stage":d.stage, "endpoint":d.endpoint, "localEndpoint":d.local_endpoint,
            "heartbeat":d.heartbeat, "outcome":outcome,
            "elapsedMs":self.started.elapsed().as_millis() as u64})
    }
}

#[derive(Clone)]
struct Host {
    vm: Arc<JavaVM>,
    link: GlobalRef,
    address: String,
    record: Vec<u8>,
    trace: ConnectionTrace,
}
impl std::fmt::Debug for Host {
    fn fmt(&self, f: &mut std::fmt::Formatter) -> std::fmt::Result {
        f.write_str("iDevTools")
    }
}
impl IdeviceProvider for Host {
    fn label(&self) -> &str {
        "iDevTools"
    }
    fn connect(&self, port: u16) -> Pending<Idevice> {
        let h = self.clone();
        Box::pin(async move {
            h.trace.connecting(&h.address, port);
            let stream: Box<dyn ReadWrite> = if h.address.is_empty() {
                let fd = {
                    let mut e =
                        h.vm.attach_current_thread()
                            .map_err(|_| IdeviceError::NoEstablishedConnection)?;
                    e.call_method(&h.link, "open", "(I)I", &[(port as i32).into()])
                        .and_then(|v| v.i())
                        .map_err(|_| IdeviceError::NoEstablishedConnection)?
                };
                if fd < 0 {
                    return Err(IdeviceError::NoEstablishedConnection);
                }
                // Android detaches ownership of exactly one endpoint for this call.
                let s = unsafe { std::os::unix::net::UnixStream::from_raw_fd(fd) };
                s.set_nonblocking(true)?;
                let stream = tokio::net::UnixStream::from_std(s)?;
                h.trace.connected(None, port);
                Box::new(stream)
            } else {
                let stream = tokio::net::TcpStream::connect((h.address.as_str(), port)).await?;
                h.trace.connected(stream.local_addr().ok().map(|a| a.to_string()), port);
                Box::new(stream)
            };
            Ok(Idevice::new(stream, "iDevTools"))
        })
    }
    fn get_pairing_file(&self) -> Pending<PairingFile> {
        let bytes = self.record.clone();
        Box::pin(async move { PairingFile::from_bytes(&bytes) })
    }
}
type Server = RemoteServerClient<Box<dyn ReadWrite>>;
struct Tunnel {
    _directory: idevice::tcp::handle::StreamHandle,
    handle: idevice::tcp::handle::AdapterHandle,
    rsd: idevice::rsd::RsdHandshake,
    dvt: Option<Server>,
    location: Option<location::Session>,
    touch: Option<UniversalHidServiceClient<Box<dyn ReadWrite>>>,
}
// Keep the heartbeat state separate from basic Lockdown authentication. A
// started socket does not mean the phone has acknowledged a heartbeat yet.
struct Heartbeat {
    id: String,
    job: tokio::task::JoinHandle<()>,
    health: Arc<AtomicU8>,
}
static HEARTBEAT: Mutex<Option<Heartbeat>> = Mutex::const_new(None);

async fn keep_alive(h: &Host, id: &str) -> ResultBox<&'static str> {
    let mut slot = HEARTBEAT.lock().await;
    if let Some(active) = slot.as_ref() {
        if active.id == id && !active.job.is_finished() {
            return Ok(if active.health.load(Ordering::Acquire) == 1 { "responding" } else { "waiting" });
        }
    }
    let was_same = slot.as_ref().is_some_and(|active| active.id == id);
    if let Some(old) = slot.take() {
        old.job.abort();
    }
    let mut client = idevice::heartbeat::HeartbeatClient::connect(h).await?;
    let health = Arc::new(AtomicU8::new(0));
    let state = health.clone();
    let job = tokio::spawn(async move {
        let mut seconds = 30;
        while let Ok(interval) = client.get_marco(seconds).await {
            if client.send_polo().await.is_err() { break; }
            state.store(1, Ordering::Release);
            seconds = interval.clamp(5, 120) + 5;
        }
        state.store(2, Ordering::Release);
    });
    *slot = Some(Heartbeat { id: id.into(), job, health });
    Ok(if was_same { "restarting" } else { "waiting" })
}

static LINK: Mutex<Option<(String, Tunnel)>> = Mutex::const_new(None);
async fn tunnel(h: &Host) -> ResultBox<Tunnel> {
    h.trace.stage("coredevice-start");
    let proxy = idevice::core_device_proxy::CoreDeviceProxy::connect(h).await?;
    h.trace.stage("coredevice-tunnel");
    let port = proxy.tunnel_info().server_rsd_port;
    let mut handle = proxy.create_software_tunnel()?.to_async_handle();
    h.trace.stage("rsd-connect");
    let mut directory = handle.connect(port).await?;
    h.trace.stage("rsd-handshake");
    let host = uuid::Uuid::parse_str(&h.get_pairing_file().await?.host_id)?;
    let rsd = discovery::discover(&mut directory, host).await?;
    Ok(Tunnel {
        _directory: directory,
        handle,
        rsd,
        dvt: None,
        location: None,
        touch: None,
    })
}
async fn developer(h: &Host, id: &str, cmd: &str, arg: &str) -> ResultBox<Value> {
    let mut guard = LINK.lock().await;
    if guard.as_ref().map(|x| x.0.as_str()) != Some(id) {
        *guard = Some((id.into(), tunnel(h).await?));
    }
    if cmd == "video" {
        return video::start(&mut guard.as_mut().unwrap().1, id).await;
    }
    let Tunnel {
        handle,
        rsd,
        dvt,
        location,
        touch,
        ..
    } = &mut guard.as_mut().unwrap().1;
    match cmd {
        "services" => {
            h.trace.stage("rsd-service-list");
            let mut names: Vec<_> = rsd.services.keys().collect();
            names.sort();
            return Ok(json!(names));
        }
        "install" => {
            if idevice::cryptexd::installed_ddi(handle, rsd)
                .await?
                .is_some()
            {
                return Ok(json!("Developer image already installed"));
            }
            let folder = std::path::Path::new(arg);
            let manifest: plist::Dictionary = plist::from_file(folder.join("BuildManifest.plist"))?;
            let identity = idevice::tss::select_cryptex_build_identity(&manifest)?.clone();
            let read = |name: &str| std::fs::read(folder.join(name));
            let assets = idevice::cryptexd::assets::Cryptex1Assets::from_parts(
                read("Image.dmg")?,
                read("Image.dmg.trustcache")?,
                read("Image.dmg.cryptex_info")?,
                read("Image.dmg.root_hash")?,
                identity,
            );
            idevice::cryptexd::install_ddi(handle, rsd, &assets).await?;
            *guard = None;
            return Ok(json!("Installed developer image. Recheck services."));
        }
        "ddi" => {
            return Ok(
                json!({"Installed":idevice::cryptexd::installed_ddi(handle,rsd).await?.is_some()}),
            );
        }
        "touch" => {
            let [x, y, state]: [u16; 3] = serde_json::from_str(arg)?;
            if touch.is_none() {
                *touch = Some(UniversalHidServiceClient::connect_rsd(handle, rsd).await?);
            }
            let hid = touch.as_mut().unwrap();
            let report = if state == 0 {
                TOUCHSCREEN_STATE_RELEASE
            } else {
                TOUCHSCREEN_STATE_CONTACT
            };
            if let Err(e) = hid.send_touchscreen(report, x, y, None).await {
                *touch = None;
                return Err(e.into());
            }
            return Ok(json!("Sent"));
        }
        "type" | "key" => {
            let keys: Vec<[u16; 2]> = if cmd == "key" {
                vec![[arg.parse()?, 0]]
            } else {
                serde_json::from_str(arg)?
            };
            if keys.is_empty() || keys.len() > 100 {
                return Err("Use 1–100 characters".into());
            }
            let mut k = UniversalHidServiceClient::connect_rsd(handle, rsd).await?;
            let mut keyboard = k.create_main_keyboard().await?;
            let result = async {
                for [code, shift] in keys {
                    let mut pressed = vec![KeyboardUsage::new(code)?];
                    if shift != 0 {
                        pressed.push(KeyboardUsage::new(225)?);
                    }
                    k.set_main_keyboard_usages(&mut keyboard, pressed).await?;
                    tokio::time::sleep(Duration::from_millis(24)).await;
                    k.set_main_keyboard_usages(&mut keyboard, []).await?;
                    tokio::time::sleep(Duration::from_millis(14)).await;
                }
                Ok::<_, MainKeyboardError>(())
            }
            .await;
            let cleanup = k.remove_main_keyboard(&mut keyboard).await;
            result?;
            cleanup?;
            return Ok(json!("Text sent"));
        }
        _ => (),
    }
    if matches!(cmd, "gps" | "clear") {
        let point = if cmd == "gps" {
            let [lat, lon]: [f64; 2] = serde_json::from_str(arg)?;
            if lat.abs() > 90. || lon.abs() > 180. {
                return Err("Invalid coordinates".into());
            }
            Some([lat, lon])
        } else {
            None
        };
        if location.is_none() {
            *location = Some(location::Session::open(Server::connect_rsd(handle, rsd).await?).await?);
        }
        let result = location.as_ref().unwrap().send(point).await;
        if result.is_err() || point.is_none() {
            *location = None;
        }
        result?;
        return Ok(if point.is_some() { json!("Simulated") } else { json!("Real location restored") });
    }
    if dvt.is_none() {
        *dvt = Some(Server::connect_rsd(handle, rsd).await?)
    }
    let server = dvt.as_mut().unwrap();
    Ok(match cmd {
        "screen" => {
            json!({"image":B64.encode(ScreenshotClient::new(server).await?.take_screenshot().await?)})
        }
        "launch" => {
            json!({"PID":ProcessControlClient::new(server).await?.launch_app(arg,None,None,false,false).await?})
        }
        "close" => {
            let pid = arg.parse::<u32>()?;
            let apps = DeviceInfoClient::new(server)
                .await?
                .running_processes()
                .await?;
            if !apps.iter().any(|a| a.pid == pid && a.is_application) {
                return Err("Choose a running app".into());
            }
            ProcessControlClient::new(server)
                .await?
                .kill_app(pid.into())
                .await?;
            json!("Close requested")
        }
        "processes" => json!(DeviceInfoClient::new(server)
            .await?
            .running_processes()
            .await?
            .into_iter()
            .map(|p| json!({"pid": p.pid, "name": p.name,"app":p.is_application}))
            .collect::<Vec<_>>()),
        "monitor" => {
            // Sysmontap pushes unsolicited samples. Keep it off the interactive DVT channel.
            let mut dedicated = Server::connect_rsd(handle, rsd).await?;
            let mut info = DeviceInfoClient::new(&mut dedicated).await?;
            let process_attributes =
                timeout(Duration::from_secs(3), info.sysmon_process_attributes())
                    .await
                    .map_err(|_| "No process attributes")??;
            let system_attributes =
                timeout(Duration::from_secs(3), info.sysmon_system_attributes())
                    .await
                    .map_err(|_| "No system attributes")??;
            let mut mon = timeout(Duration::from_secs(3), SysmontapClient::new(&mut dedicated))
                .await
                .map_err(|_| "No monitor channel")??;
            mon.set_config(&SysmontapConfig {
                system_attributes: system_attributes.clone(),
                process_attributes,
                interval_ms: 1000,
            })
            .await?;
            timeout(Duration::from_secs(4), mon.start())
                .await
                .map_err(|_| "No monitor start reply")??;
            let sample = timeout(Duration::from_secs(6), async {
                loop {
                    let s = mon.next_sample().await?;
                    if s.system_cpu_usage.is_some() || s.system.is_some() {
                        return Ok::<_, IdeviceError>(s);
                    }
                }
            })
            .await
            .map_err(|_| "No system sample")??;
            // The first CPU row frequently has only zeroes. Sample one interval.
            let sample = timeout(Duration::from_millis(2200), async {
                loop {
                    let s = mon.next_sample().await?;
                    if s.system_cpu_usage.is_some() && s.system.is_some() {
                        return Ok::<_, IdeviceError>(s);
                    }
                }
            })
            .await
            .ok()
            .and_then(Result::ok)
            .unwrap_or(sample);
            mon.stop().await?;
            let mut out = json!({"CPU":sample.system_cpu_usage});
            for (name, value) in system_attributes
                .iter()
                .zip(sample.system.unwrap_or_default())
            {
                out[name] = json!(value)
            }
            out
        }
        _ => return Err("Unknown tool".into()),
    })
}

async fn run(h: &Host, req: &Value) -> ResultBox<Value> {
    let cmd = req["cmd"].as_str().ok_or("Missing command")?;
    let arg = req["arg"].as_str().unwrap_or("");
    let id = req["id"].as_str().unwrap_or("");
    if cmd == "backupProbe" || cmd == "backup" {
        let mut l = LockdownClient::connect(h).await?;
        l.start_session(&h.get_pairing_file().await?).await?;
        let encrypted = l
            .get_value(None, Some("com.apple.mobile.backup"))
            .await
            .ok()
            .and_then(|v| v.as_dictionary()?.get("WillEncrypt")?.as_boolean());
        let mut client = idevice::mobilebackup2::MobileBackup2Client::connect(h).await?;
        if cmd == "backupProbe" {
            return Ok(json!(match encrypted {
                Some(true) => "Encrypted",
                Some(false) => "Unencrypted",
                None => "Unknown",
            }));
        }
        if encrypted == Some(true) {
            return Err("Encrypted backups are enabled. Settings have not been changed.".into());
        }
        return backup::receive(
            &mut client,
            req["uid"].as_str().ok_or("Missing device")?,
            std::path::Path::new(arg),
            req["data"] != "all",
        )
        .await;
    }
    if cmd == "validateJson" {
        use serde::Deserialize;
        let mut reader = serde_json::Deserializer::from_reader(std::io::BufReader::new(
            std::fs::File::open(arg)?,
        ));
        serde::de::IgnoredAny::deserialize(&mut reader)?;
        reader.end()?;
        return Ok(json!("Valid JSON"));
    }
    if cmd == "appReplace" {
        use idevice::house_arrest::HouseArrestClient;
        let data = req["data"].as_str().ok_or("Missing document")?;
        let params: Value = serde_json::from_str(data)?;
        let bundle = params["bundle"].as_str().ok_or("Missing app identifier")?;
        if bundle.is_empty()
            || !bundle
                .bytes()
                .all(|c| c.is_ascii_alphanumeric() || b".-_".contains(&c))
            || arg
                .split('/')
                .any(|p| matches!(p, "" | "." | "..") || p.contains('\0'))
        {
            return Err("Invalid app path".into());
        }
        let mut access = None;
        if arg.starts_with("Documents/") {
            access = HouseArrestClient::connect(h)
                .await?
                .vend_documents(bundle)
                .await
                .ok();
        }
        let mut afc = match access {
            Some(client) => client,
            None => HouseArrestClient::connect(h)
                .await?
                .vend_container(bundle)
                .await
                .map_err(|_| "iOS did not grant access to this app. Export a copy instead.")?,
        };
        return transfer::transfer(&mut afc, "replace", &format!("/{arg}"), data).await;
    }
    if cmd == "fileMetadata" {
        return archive::metadata(&B64.decode(req["data"].as_str().ok_or("Missing record")?)?);
    }
    if cmd == "inspectArchive" {
        return archive::inspect(
            &plist::Value::from_file(arg)?,
            req["data"].as_str().unwrap_or("0").parse()?,
        );
    }
    if cmd == "plistFile" {
        let doc = plist::Value::from_file(arg)?;
        let params: Value =
            serde_json::from_str(req["data"].as_str().ok_or("Missing destination")?)?;
        let file = params["out"].as_str().ok_or("Missing output")?;
        if params["binary"] == true {
            doc.to_file_binary(file)?
        } else {
            doc.to_file_xml(file)?
        }
        return Ok(json!("OK"));
    }
    if cmd == "plist" {
        let data = B64.decode(req["data"].as_str().ok_or("Missing plist")?)?;
        let value = plist::Value::from_reader(std::io::Cursor::new(data))?;
        let mut out = Vec::new();
        if arg == "binary" {
            value.to_writer_binary(&mut out)?;
        } else {
            value.to_writer_xml(&mut out)?;
        }
        return Ok(json!(B64.encode(out)));
    }
    if cmd == "videoStop" || cmd == "reset" {
        video::stop(id);
        if cmd == "videoStop" {
            return Ok(Value::Null);
        }
    }
    if cmd == "reset" {
        let mut heartbeat = HEARTBEAT.lock().await;
        if heartbeat.as_ref().is_some_and(|active| active.id == id) {
            if let Some(old) = heartbeat.take() { old.job.abort(); }
        }
        let mut current = LINK.lock().await;
        if current.as_ref().is_some_and(|(active, _)| active == id) {
            *current = None;
        }
        return Ok(Value::Null);
    }
    if cmd == "trustedInfo" && !h.address.is_empty() {
        return Err("Automatic reconnect requires the same USB device".into());
    }
    if matches!(cmd, "pair" | "identify" | "info" | "trustedInfo" | "wireless") {
        let mut l = LockdownClient::connect(h).await?;
        // Wi-Fi requires the existing USB trust record before reading device identity.
        if !h.address.is_empty() {
            if cmd == "pair" || cmd == "identify" {
                return Err("Use USB for initial pairing".into());
            }
            h.trace.stage("lockdown-session");
            l.start_session(&h.get_pairing_file().await?).await?;
        }
        h.trace.stage("device-identity");
        let uid = l.get_value(Some("UniqueDeviceID"), None).await?;
        let uid = uid.as_string().ok_or("Unlock iPhone to identify it")?;
        if cmd == "identify" {
            return Ok(json!({"uid":uid}));
        }
        if req["uid"].as_str() != Some(uid) {
            return Err(Box::new(IdentityMismatch));
        }
        if cmd == "pair" {
            if !h.address.is_empty() {
                return Err("Pair by USB".into());
            }
            let guid = || uuid::Uuid::new_v4().to_string().to_uppercase();
            let pair = l.pair(guid(), guid(), Some("iDevTools")).await?;
            return Ok(json!({"record":B64.encode(pair.serialize()?)}));
        }
        if h.address.is_empty() {
            h.trace.stage("lockdown-session");
            l.start_session(&h.get_pairing_file().await?).await?;
        }
        if cmd == "wireless" {
            h.trace.stage("wireless-setup");
            l.set_value(
                "EnableWifiConnections",
                true.into(),
                Some("com.apple.mobile.wireless_lockdown"),
            )
            .await?;
            return Ok(json!("Wireless connections enabled"));
        }
        h.trace.stage("device-info");
        let info = l.get_value(None, None).await?;
        let mut out = json!({});
        for key in [
            "DeviceName",
            "ProductType",
            "ProductVersion",
            "BuildVersion",
            "HardwareModel",
            "CPUArchitecture",
            "DeviceClass",
            "DeviceColor",
            "ActivationState",
            "ProductName",
            "RegionInfo",
            "ModelNumber",
            "TelephonyCapability",
            "BluetoothAddress",
            "TimeZone",
            "TimeIntervalSince1970",
            "CurrentLocation",
            "WiFiAddress",
        ] {
            if let Some(v) = info.as_dictionary().and_then(|d| d.get(key)) {
                out[key] = json!(v)
            }
        }
        if let Ok(v) = l.get_value(None, Some("com.apple.disk_usage")).await {
            if let Some(disk) = v.as_dictionary() {
                out["Storage"] = json!(disk
                    .iter()
                    .filter(|(_, v)| v.as_unsigned_integer().is_some())
                    .collect::<std::collections::BTreeMap<_, _>>());
            }
            for key in ["TotalDiskCapacity", "TotalDataAvailable"] {
                if let Some(x) = v.as_dictionary().and_then(|d| d.get(key)) {
                    out[key] = json!(x)
                }
            }
        }
        // Basic information succeeded even if the separate dynamic heartbeat
        // service is inaccessible. Preserve that distinction in the connection UI.
        if cmd == "info" && !h.address.is_empty() {
            h.trace.stage("heartbeat");
            let status = match timeout(Duration::from_secs(8), keep_alive(h, id)).await {
                Ok(Ok(status)) => status,
                Ok(Err(_)) => "unavailable",
                Err(_) => "timed-out",
            };
            h.trace.heartbeat(status);
        }
        return Ok(out);
    }
    Ok(match cmd {
        "battery" => json!(
            Diagnostics::connect(h)
                .await?
                .ioregistry(None, None, Some("AppleSmartBattery"))
                .await?
        ),
        "diagnostics" => json!(Diagnostics::connect(h).await?.all().await?),
        "restart" => {
            Diagnostics::connect(h).await?.restart().await?;
            json!("Restart requested")
        }
        "shutdown" => {
            Diagnostics::connect(h).await?.shutdown().await?;
            json!("Shutdown requested")
        }
        "mode" => {
            json!({"Developer Mode":idevice::mobile_image_mounter::ImageMounter::connect(h).await?.query_developer_mode_status().await?})
        }
        "reveal" => {
            idevice::amfi::AmfiClient::connect(h)
                .await?
                .reveal_developer_mode_option_in_ui()
                .await?;
            json!(
                "Open Settings → Privacy & Security → Developer Mode on the iPhone. Restart and confirm there."
            )
        }
        "images" => json!(
            idevice::mobile_image_mounter::ImageMounter::connect(h)
                .await?
                .copy_devices()
                .await?
        ),
        "apps" => {
            let mut options = plist::Dictionary::new();
            options.insert("ApplicationType".into(), "Any".into());
            options.insert(
                "ReturnAttributes".into(),
                plist::Value::Array(
                    [
                        "CFBundleIdentifier",
                        "CFBundleDisplayName",
                        "CFBundleName",
                        "CFBundleShortVersionString",
                        "CFBundleVersion",
                        "ApplicationType",
                        "UIFileSharingEnabled",
                        "MinimumOSVersion",
                        "StaticDiskUsage",
                        "DynamicDiskUsage",
                    ]
                    .iter()
                    .map(|k| plist::Value::from(*k))
                    .collect(),
                ),
            );
            let apps = idevice::installation_proxy::InstallationProxyClient::connect(h)
                .await?
                .browse(Some(plist::Value::Dictionary(options)))
                .await?;
            let mut out = vec![];
            for v in apps {
                let field = |k: &str| {
                    v.as_dictionary()
                        .and_then(|d| d.get(k))
                        .and_then(|x| x.as_string())
                        .unwrap_or("")
                };
                let key = field("CFBundleIdentifier");
                if key.is_empty() {
                    continue;
                }
                let name = field("CFBundleDisplayName");
                let title = if name.is_empty() {
                    field("CFBundleName")
                } else {
                    name
                };
                let attr = |k: &str| v.as_dictionary().and_then(|d| d.get(k));
                out.push(json!({"name":title,"version":field("CFBundleShortVersionString"),"id":key,"type":field("ApplicationType"),"build":field("CFBundleVersion"),"minimum":field("MinimumOSVersion"),"sharing":attr("UIFileSharingEnabled"),"binary":attr("StaticDiskUsage"),"data":attr("DynamicDiskUsage")}));
            }
            out.sort_by(|a, b| a["name"].as_str().cmp(&b["name"].as_str()));
            json!(out)
        }
        "logs" => {
            let mut logs = idevice::syslog_relay::SyslogRelayClient::connect(h).await?;
            let mut lines = vec![logs.next().await?];
            while lines.len() < 40 {
                if let Ok(Ok(line)) = timeout(Duration::from_millis(100), logs.next()).await {
                    lines.push(line)
                } else {
                    break;
                }
            }
            json!(lines)
        }
        "crashes" => json!(
            idevice::crashreportcopymobile::CrashReportCopyMobileClient::connect(h)
                .await?
                .ls(None)
                .await?
        ),
        "report" => json!(String::from_utf8_lossy(
            &idevice::crashreportcopymobile::CrashReportCopyMobileClient::connect(h)
                .await?
                .pull(arg)
                .await?
        )),
        "installIpa" => {
            use idevice::{afc::AfcClient, installation_proxy::InstallationProxyClient};
            let mut afc = AfcClient::connect(h).await?;
            let dir = "PublicStaging";
            if afc.get_file_info(dir).await.is_err() {
                afc.mk_dir(dir).await?;
            }
            let mut proxy = InstallationProxyClient::connect(h).await?;
            let source = req["data"].as_str().ok_or("Missing IPA")?;
            let uploaded = transfer::transfer(&mut afc, "push", dir, source).await?;
            let tmp = uploaded.as_str().ok_or("Missing staging path")?;
            let path = format!("{tmp}.ipa");
            if let Err(e) = afc.rename(tmp, &path).await {
                let _ = afc.remove(tmp).await;
                return Err(e.into());
            }
            let result = timeout(Duration::from_secs(300), proxy.install(&path, None)).await;
            let _ = afc.remove(&path).await;
            result.map_err(|_| "Install timed out. Check the iPhone before retrying.")??;
            json!("App installed")
        }
        "files" | "browse" | "pull" | "push" | "replace" | "fileAction" | "entryKinds" => {
            use idevice::afc::AfcClient;
            let mut afc = AfcClient::connect(h).await?;
            if arg.split('/').any(|s| s == "..") {
                return Err("Invalid path".into());
            }
            match cmd {
                "entryKinds" => {
                    let names: Vec<String> =
                        serde_json::from_str(req["data"].as_str().ok_or("Missing entries")?)?;
                    let mut kinds = serde_json::Map::new();
                    for name in names.into_iter().take(24) {
                        if name.is_empty() || name == "." || name == ".." || name.contains(['/', '\0']) {
                            continue;
                        }
                        let path = format!("{}/{}", arg.trim_end_matches('/'), name);
                        if let Ok(stat) = afc.get_file_info(path).await {
                            kinds.insert(name, json!(stat.st_ifmt == "S_IFDIR"));
                        }
                    }
                    Value::Object(kinds)
                }
                "fileAction" => {
                    let data = req["data"].as_str().ok_or("Missing operation")?;
                    transfer::file_action(&mut afc, arg, data).await?
                }
                "browse" => {
                    let stat = afc.get_file_info(arg).await?;
                    if stat.st_ifmt == "S_IFDIR" {
                        json!({"path":arg,"entries":afc.list_dir(arg).await?})
                    } else {
                        json!({"path":arg,"size":stat.size,"modified":stat.modified.to_string()})
                    }
                }
                "files" => json!(afc.list_dir(arg).await?),
                _ => {
                    transfer::transfer(
                        &mut afc,
                        cmd,
                        arg,
                        req["data"].as_str().ok_or("Missing file")?,
                    )
                    .await?
                }
            }
        }
        _ => developer(h, id, cmd, arg).await?,
    })
}

fn retryable_transport(e: &(dyn std::error::Error + 'static)) -> bool {
    use std::io::ErrorKind;
    e.is::<tokio::time::error::Elapsed>()
        || match e.downcast_ref::<IdeviceError>() {
            Some(IdeviceError::Socket(io)) => matches!(
                io.kind(),
                ErrorKind::ConnectionRefused
                    | ErrorKind::ConnectionReset
                    | ErrorKind::ConnectionAborted
                    | ErrorKind::BrokenPipe
                    | ErrorKind::NotConnected
                    | ErrorKind::TimedOut
                    | ErrorKind::UnexpectedEof
                    | ErrorKind::NetworkUnreachable
                    | ErrorKind::HostUnreachable
            ),
            Some(IdeviceError::Timeout | IdeviceError::NoEstablishedConnection | IdeviceError::DeviceNotFound) => true,
            _ => false,
        }
}

fn diagnostic_outcome(e: &(dyn std::error::Error + 'static)) -> &'static str {
    use std::io::ErrorKind;
    if e.is::<tokio::time::error::Elapsed>() { return "timeout"; }
    if e.is::<IdentityMismatch>() { return "different-device"; }
    match e.downcast_ref::<IdeviceError>() {
        Some(IdeviceError::Socket(io)) => match io.kind() {
            ErrorKind::ConnectionRefused => "refused",
            ErrorKind::ConnectionReset | ErrorKind::ConnectionAborted => "reset",
            ErrorKind::NetworkUnreachable | ErrorKind::HostUnreachable => "no-route",
            ErrorKind::PermissionDenied => "permission-denied",
            ErrorKind::TimedOut => "timeout",
            ErrorKind::BrokenPipe | ErrorKind::NotConnected | ErrorKind::UnexpectedEof => "closed",
            _ => "socket-error",
        },
        Some(IdeviceError::Timeout) => "timeout",
        Some(IdeviceError::InvalidHostID | IdeviceError::UserDeniedPairing | IdeviceError::GetProhibited) => "trust-rejected",
        Some(IdeviceError::DeviceLocked | IdeviceError::PasswordProtected | IdeviceError::PairingDialogResponsePending) => "device-locked-or-consent",
        Some(IdeviceError::Rustls(_) | IdeviceError::TlsBuilderFailed(_)) => "tls-failed",
        Some(IdeviceError::NoEstablishedConnection | IdeviceError::DeviceNotFound) => "not-connected",
        Some(IdeviceError::ServiceNotFound | IdeviceError::DeveloperModeNotEnabled | IdeviceError::ImageNotMounted) => "service-unavailable",
        _ => "protocol-error",
    }
}

#[cfg(test)]
mod reconnect_tests {
    use super::*;
    use std::io::ErrorKind;

    #[test]
    fn only_connectivity_failures_are_retried() {
        assert!(retryable_transport(&IdeviceError::Timeout));
        assert!(retryable_transport(&IdeviceError::Socket(ErrorKind::ConnectionReset.into())));
        assert!(!retryable_transport(&IdeviceError::Socket(ErrorKind::InvalidData.into())));
        assert!(!retryable_transport(&IdeviceError::DeviceLocked));
        assert!(!retryable_transport(&IdeviceError::PasswordProtected));
        assert!(!retryable_transport(&IdeviceError::InvalidHostID));
        assert!(retryable_transport(&IdeviceError::Socket(ErrorKind::NetworkUnreachable.into())));
        assert!(retryable_transport(&IdeviceError::Socket(ErrorKind::HostUnreachable.into())));
        assert!(!retryable_transport(&IdeviceError::Socket(ErrorKind::PermissionDenied.into())));
        assert!(!retryable_transport(&IdentityMismatch));
        assert_eq!(diagnostic_outcome(&IdentityMismatch), "different-device");
    }

    #[test]
    fn endpoint_trace_distinguishes_the_failed_stage_without_secrets() {
        let trace = ConnectionTrace::new();
        trace.connecting("192.0.2.2", LockdownClient::LOCKDOWND_PORT);
        let snapshot = trace.snapshot(diagnostic_outcome(&IdeviceError::Socket(ErrorKind::ConnectionRefused.into())));
        assert_eq!(snapshot["stage"], "lockdown-tcp-connect");
        assert_eq!(snapshot["endpoint"], "192.0.2.2:62078");
        assert_eq!(snapshot["outcome"], "refused");
        assert!(snapshot["localEndpoint"].is_null());
        trace.connected(Some("192.0.2.1:1234".into()), LockdownClient::LOCKDOWND_PORT);
        trace.stage("device-identity");
        let snapshot = trace.snapshot(diagnostic_outcome(&IdeviceError::InvalidHostID));
        assert_eq!(snapshot["stage"], "device-identity");
        assert_eq!(snapshot["outcome"], "trust-rejected");
        assert_eq!(snapshot["localEndpoint"], "192.0.2.1:1234");
        trace.connecting("192.0.2.2", 49152);
        assert_eq!(trace.snapshot("timeout")["stage"], "service-tcp-connect");
        assert!(trace.snapshot("timeout")["localEndpoint"].is_null());
    }
}

#[no_mangle]
pub extern "system" fn Java_dev_idev_Link_execute(
    mut env: JNIEnv,
    obj: JObject,
    input: JString,
) -> jstring {
    static RT: OnceLock<tokio::runtime::Runtime> = OnceLock::new();
    let trace = ConnectionTrace::new();
    let call = || -> ResultBox<Value> {
        let raw: String = env.get_string(&input)?.into();
        let req: Value = serde_json::from_str(&raw)?;
        let host = Host {
            vm: Arc::new(env.get_java_vm()?),
            link: env.new_global_ref(obj)?,
            address: req["address"].as_str().unwrap_or("").into(),
            record: B64.decode(req["record"].as_str().unwrap_or(""))?,
            trace: trace.clone(),
        };
        let rt = RT.get_or_init(|| {
            tokio::runtime::Builder::new_multi_thread()
                .worker_threads(3)
                .enable_all()
                .build()
                .unwrap()
        });
        rt.block_on(async {
            if matches!(
                req["cmd"].as_str(),
                Some("installIpa" | "pull" | "push" | "fileAction" | "replace" | "appReplace" | "backup" | "plistFile")
            ) {
                return run(&host, &req).await;
            }
            let limit = if req["cmd"] == "install" {
                300
            } else if req["cmd"] == "pair" {
                90
            } else {
                25
            };
            let result = timeout(Duration::from_secs(limit), run(&host, &req)).await;
            if result.is_err() {
                if let Ok(mut guard) = LINK.try_lock() {
                    if guard
                        .as_ref()
                        .is_some_and(|(active, _)| Some(active.as_str()) == req["id"].as_str())
                    {
                        *guard = None
                    }
                }
            }
            result?
        })
    };
    let value = match std::panic::catch_unwind(std::panic::AssertUnwindSafe(call)) {
        Ok(Ok(v)) => json!({"result":v,"diagnostic":trace.snapshot("ok")}),
        Ok(Err(e)) => {
            let mut msg = e.to_string();
            if let Some(cause) = e.source() {
                msg.push_str(&format!(" ({cause})"))
            }
            json!({"error":msg, "retryableTransport": retryable_transport(e.as_ref()),
                "diagnostic":trace.snapshot(diagnostic_outcome(e.as_ref()))})
        }
        Err(_) => json!({"error":"Native service interrupted", "diagnostic":trace.snapshot("interrupted")}),
    };
    env.new_string(value.to_string())
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}
