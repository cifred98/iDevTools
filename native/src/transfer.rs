use super::*;
use idevice::afc::{opcode::AfcFopenMode, AfcClient};
use std::io::{Read, Write};

const BLOCK: usize = 256 * 1024;
async fn copy_or_compare(
    afc: &mut AfcClient,
    path: &str,
    local: &str,
    compare: bool,
) -> ResultBox<()> {
    let stat = afc.get_file_info(path).await?;
    if stat.st_ifmt != "S_IFREG" {
        return Err("Expected a regular file".into());
    }
    let mut remaining = stat.size;
    let mut disk = if compare {
        std::fs::File::open(local)?
    } else {
        std::fs::File::create(local)?
    };
    if compare && disk.metadata()?.len() != remaining as u64 {
        return Err("File size changed".into());
    }
    let mut src = afc.open(path, AfcFopenMode::RdOnly).await?;
    let mut buf = vec![0; BLOCK];
    while remaining > 0 {
        let part = src.read_n(remaining.min(BLOCK)).await?;
        if part.is_empty() || part.len() > remaining {
            return Err("Incomplete transfer".into());
        }
        if compare {
            disk.read_exact(&mut buf[..part.len()])?;
            if buf[..part.len()] != part {
                return Err("File contents changed".into());
            }
        } else {
            disk.write_all(&part)?;
        }
        remaining -= part.len()
    }
    src.close().await?;
    Ok(())
}
pub async fn transfer(afc: &mut AfcClient, cmd: &str, path: &str, data: &str) -> ResultBox<Value> {
    if cmd == "pull" {
        copy_or_compare(afc, path, data, false).await?;
        return Ok(json!({"file":data}));
    }
    let temp = if cmd == "replace" {
        format!("{path}.{}.tmp", uuid::Uuid::new_v4())
    } else {
        format!(
            "{}/idev-{}.bin",
            path.trim_end_matches('/'),
            uuid::Uuid::new_v4()
        )
    };
    let (src, original) = if cmd == "replace" {
        let docs: Value = serde_json::from_str(data)?;
        (
            docs["new"].as_str().ok_or("Missing update")?.to_owned(),
            Some(docs["old"].as_str().ok_or("Missing original")?.to_owned()),
        )
    } else {
        (data.to_owned(), None)
    };
    let sqlite = if let Some(ref old) = original {
        let mut header = [0u8; 16];
        std::fs::File::open(old)?.read_exact(&mut header).is_ok() && &header == b"SQLite format 3\0"
    } else {
        false
    };
    if let Some(ref old) = original {
        copy_or_compare(afc, path, old, true).await.map_err(|_| {
            "Original is missing, inaccessible or changed on iPhone. No replacement made."
        })?;
    }
    let result: ResultBox<()> = async {
        let mut disk = std::fs::File::open(&src)?;
        let mut dst = afc.open(&temp, AfcFopenMode::WrOnly).await?;
        let mut buf = vec![0; BLOCK];
        loop {
            let n = disk.read(&mut buf)?;
            if n == 0 {
                break;
            }
            dst.write_entire(&buf[..n]).await?;
        }
        dst.close().await?;
        if let Some(old) = original {
            copy_or_compare(afc, &temp, &src, true).await?;
            copy_or_compare(afc, path, &old, true).await?;
            if sqlite {
                let (parent, name) = path.rsplit_once('/').ok_or("Missing parent folder")?;
                let entries = afc
                    .list_dir(if parent.is_empty() { "/" } else { parent })
                    .await?;
                if ["-wal", "-shm", "-journal"]
                    .iter()
                    .any(|suffix| entries.contains(&format!("{name}{suffix}")))
                {
                    return Err(
                        "Database has journal files. Close the app or export a copy.".into(),
                    );
                }
            }
            afc.rename(&temp, path).await?;
        }
        Ok(())
    }
    .await;
    if let Err(e) = result {
        let _ = afc.remove(&temp).await;
        return Err(e);
    }
    Ok(json!(if cmd == "replace" { "Saved" } else { &temp }))
}
