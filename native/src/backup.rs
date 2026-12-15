use super::*;
use idevice::mobilebackup2::{
    BackupDelegate, BackupProgress, DirEntryInfo, FsBackupDelegate, MobileBackup2Client,
};
use std::{
    io::{Read, Write},
    path::Path,
    sync::atomic::{AtomicU64, Ordering},
};
type Async<'a, T> = Pin<Box<dyn Future<Output = T> + Send + 'a>>;
type Op<'a, T> = Async<'a, Result<T, IdeviceError>>;
struct Session {
    bytes: AtomicU64,
    total: AtomicU64,
    percent: AtomicU64,
    skip: bool,
}

// DeviceLink can send a hashed name before Manifest.db. Leave an empty placeholder
// for move operations; the Android index pass removes it after the session.
struct Filter {
    file: Box<dyn Write + Send>,
    first: bool,
    discard: bool,
}
fn media(b: &[u8]) -> bool {
    b.starts_with(&[255, 216, 255])
        || b.starts_with(b"\x89PNG\r\n\x1a\n")
        || b.starts_with(b"GIF89a")
        || b.get(4..8) == Some(b"ftyp")
        || b.starts_with(b"RIFF") && b.get(8..12) == Some(b"WEBP")
}
impl Write for Filter {
    fn write(&mut self, buf: &[u8]) -> std::io::Result<usize> {
        if self.first && !buf.is_empty() {
            self.discard = media(buf);
            self.first = false
        }
        if self.discard {
            Ok(buf.len())
        } else {
            self.file.write(buf)
        }
    }
    fn flush(&mut self) -> std::io::Result<()> {
        self.file.flush()
    }
}
impl BackupDelegate for Session {
    fn get_free_disk_space(&self, p: &Path) -> u64 {
        FsBackupDelegate.get_free_disk_space(p)
    }
    fn open_file_read<'a>(&'a self, p: &'a Path) -> Op<'a, Box<dyn Read + Send>> {
        FsBackupDelegate.open_file_read(p)
    }
    fn create_file_write<'a>(&'a self, p: &'a Path) -> Op<'a, Box<dyn Write + Send>> {
        Box::pin(async move {
            let file = FsBackupDelegate.create_file_write(p).await?;
            if self.skip {
                Ok(Box::new(Filter {
                    file,
                    first: true,
                    discard: false,
                }) as Box<dyn Write + Send>)
            } else {
                Ok(file)
            }
        })
    }
    fn create_dir_all<'a>(&'a self, p: &'a Path) -> Op<'a, ()> {
        FsBackupDelegate.create_dir_all(p)
    }
    fn remove<'a>(&'a self, p: &'a Path) -> Op<'a, ()> {
        FsBackupDelegate.remove(p)
    }
    fn rename<'a>(&'a self, a: &'a Path, b: &'a Path) -> Op<'a, ()> {
        FsBackupDelegate.rename(a, b)
    }
    fn copy<'a>(&'a self, a: &'a Path, b: &'a Path) -> Op<'a, ()> {
        FsBackupDelegate.copy(a, b)
    }
    fn exists<'a>(&'a self, p: &'a Path) -> Async<'a, bool> {
        FsBackupDelegate.exists(p)
    }
    fn is_dir<'a>(&'a self, p: &'a Path) -> Async<'a, bool> {
        FsBackupDelegate.is_dir(p)
    }
    fn list_dir<'a>(&'a self, p: &'a Path) -> Op<'a, Vec<DirEntryInfo>> {
        FsBackupDelegate.list_dir(p)
    }
    fn on_progress(&self, p: BackupProgress) {
        self.bytes.store(p.session_bytes_done, Ordering::Relaxed);
        self.total.store(p.session_bytes_total, Ordering::Relaxed);
        self.percent
            .store((p.overall_progress * 100.0) as u64, Ordering::Relaxed);
    }
}
pub async fn receive(
    client: &mut MobileBackup2Client,
    uid: &str,
    root: &Path,
    skip: bool,
) -> ResultBox<Value> {
    if uid.is_empty() || !uid.bytes().all(|c| c.is_ascii_alphanumeric() || c == b'-') {
        return Err("Invalid device ID".into());
    }
    let session = Session {
        bytes: AtomicU64::new(0),
        total: AtomicU64::new(0),
        percent: AtomicU64::new(0),
        skip,
    };
    let store = root.join("transfer");
    std::fs::create_dir_all(&store)?;
    // A failed DeviceLink update may leave an inconsistent manifest.
    let marker = root.join("ready");
    if marker.exists() {
        std::fs::remove_file(marker)?;
    }
    let options = if !skip && !store.join(uid).join("Manifest.plist").exists() {
        let mut options = plist::Dictionary::new();
        options.insert("ForceFullBackup".into(), true.into());
        Some(options)
    } else {
        None
    };
    let backup = client.backup_from_path(&store, Some(uid), options, &session);
    tokio::pin!(backup);
    loop {
        tokio::select! {
            result=&mut backup=>{if let Some(reply)=result? { if let Some(code)=reply.get("ErrorCode").and_then(|v|v.as_signed_integer()).filter(|v|*v!=0){return Err(format!("MobileBackup2 error {code}").into())} }break}
            _=tokio::time::sleep(Duration::from_millis(500))=>{
                if root.join("cancel").exists(){return Err("Cancelled".into())}
                if session.get_free_disk_space(root)<256*1024*1024{return Err("Low storage on Android".into())}
                let temp = root.join("progress.tmp");
                std::fs::write(&temp,format!("{} {} {}",session.bytes.load(Ordering::Relaxed),session.total.load(Ordering::Relaxed),session.percent.load(Ordering::Relaxed)))?;
                std::fs::rename(temp, root.join("progress"))?;
            }
        }
    }
    let dir = store.join(uid);
    let status = plist::Value::from_file(dir.join("Status.plist"))?;
    if status
        .as_dictionary()
        .and_then(|d| d.get("SnapshotState"))
        .and_then(plist::Value::as_string)
        != Some("finished")
    {
        return Err("The iPhone did not finish its snapshot".into());
    }
    let meta = plist::Value::from_file(dir.join("Manifest.plist"))?;
    if meta
        .as_dictionary()
        .and_then(|m| m.get("IsEncrypted"))
        .and_then(|v| v.as_boolean())
        == Some(true)
    {
        return Err("Encrypted backup cannot be browsed".into());
    }
    if !dir.join("Manifest.db").is_file() {
        return Err("Missing backup index".into());
    }
    Ok(json!("Ready"))
}
