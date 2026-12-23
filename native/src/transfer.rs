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
        format!(
            "{}/idev-{}.tmp",
            path.rsplit_once('/').ok_or("Missing parent")?.0,
            uuid::Uuid::new_v4()
        )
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
        check_folder(afc, checked_parent(path)?).await?;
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

// Browser mutations use only the already paired, media-scoped AFC client, never House Arrest.
fn checked_parent(path: &str) -> ResultBox<&str> {
    let relative = path.strip_prefix('/').ok_or("Expected an absolute path")?;
    if relative.split('/').any(|part| {
        part.is_empty()
            || part.len() > 255
            || part == "."
            || part == ".."
            || part.trim() != part
            || part
                .chars()
                .any(|c| c.is_control() || matches!(c, '\\' | ':'))
    }) {
        return Err("Invalid file path".into());
    }
    let (parent, _) = path.rsplit_once('/').ok_or("Missing folder")?;
    Ok(if parent.is_empty() { "/" } else { parent })
}

async fn check_folder(afc: &mut AfcClient, dir: &str) -> ResultBox<()> {
    // Refuse to walk through an alias, including on destructive operations.
    for (i, _) in dir
        .match_indices('/')
        .skip(1)
        .chain(std::iter::once((dir.len(), "")))
    {
        if afc.get_file_info(&dir[..i]).await?.st_ifmt != "S_IFDIR" {
            return Err("Choose a real folder, not a link".into());
        }
    }
    Ok(())
}

async fn require_missing(afc: &mut AfcClient, target: &str) -> ResultBox<()> {
    // A permission failure or transport error is not evidence that a name is free.
    match afc.get_file_info(target).await {
        Err(idevice::IdeviceError::Afc(idevice::afc::errors::AfcError::ObjectNotFound)) => Ok(()),
        Ok(_) => Err("Name already in use. Refresh and choose another name.".into()),
        Err(error) => Err(error.into()),
    }
}

pub async fn file_action(afc: &mut AfcClient, target: &str, data: &str) -> ResultBox<Value> {
    let params: Value = serde_json::from_str(data)?;
    let op = params["action"].as_str().ok_or("Missing action")?;
    let source = params["source"].as_str().ok_or("Missing source")?;
    let dir = checked_parent(target)?;
    check_folder(afc, dir).await?;
    if matches!(op, "delete" | "rename") {
        let parent = checked_parent(source)?;
        if parent != dir {
            check_folder(afc, parent).await?;
        }
        let stat = afc.get_file_info(source).await?;
        if !matches!(stat.st_ifmt.as_str(), "S_IFREG" | "S_IFDIR") {
            return Err("Only regular files and folders can be changed".into());
        }
        if op == "delete" {
            if source != target {
                return Err("Selection changed".into());
            }
            if stat.st_ifmt == "S_IFDIR"
                && afc
                    .list_dir(source)
                    .await?
                    .iter()
                    .any(|s| s != "." && s != ".." && !s.is_empty())
            {
                return Err("Only empty folders can be deleted".into());
            }
            afc.remove(source).await?; // Non-recursive even if another item appeared.
            return Ok(json!("Deleted"));
        }
        if target.starts_with(&format!("{source}/")) || source == target {
            return Err("Invalid move".into());
        }
        require_missing(afc, target).await?;
        afc.rename(source, target).await?;
        return Ok(json!(if parent == dir { "Renamed" } else { "Moved" }));
    }
    if !source.is_empty() {
        return Err("Unexpected source".into());
    }
    require_missing(afc, target).await?;
    if op == "mkdir" {
        afc.mk_dir(target).await?;
        return Ok(json!("Folder created"));
    }
    // Never open the requested destination for truncation. Stage bytes in a fresh sibling,
    // verify before publishing, and narrow the AFC check-to-rename race as much as possible.
    let temp = match op {
        "push" => {
            let local = params["file"].as_str().ok_or("Missing upload")?;
            transfer(afc, "push", dir, local)
                .await?
                .as_str()
                .ok_or("Missing staging path")?
                .to_owned()
        }
        "create" => {
            let name = format!(
                "{}/idev-{}.tmp",
                dir.trim_end_matches('/'),
                uuid::Uuid::new_v4()
            );
            afc.open(&name, AfcFopenMode::WrOnly).await?.close().await?;
            name
        }
        _ => return Err("Unknown file operation".into()),
    };
    let result: ResultBox<()> = async {
        if op == "push" {
            copy_or_compare(
                afc,
                &temp,
                params["file"].as_str().ok_or("Missing upload")?,
                true,
            )
            .await?;
        } else if afc.get_file_info(&temp).await?.size != 0 {
            return Err("Could not create an empty file".into());
        }
        require_missing(afc, target).await?;
        afc.rename(&temp, target).await?;
        Ok(())
    }
    .await;
    if let Err(error) = result {
        let _ = afc.remove(&temp).await;
        return Err(error);
    }
    Ok(json!(if op == "push" {
        "Uploaded"
    } else {
        "File created"
    }))
}

#[cfg(test)]
mod browser_tests {
    use super::checked_parent;
    #[test]
    fn only_absolute_leaf_paths_are_mutable() {
        assert_eq!(checked_parent("/notes.txt").unwrap(), "/");
        assert_eq!(checked_parent("/folder/é.md").unwrap(), "/folder");
        for bad in [
            "", "/", "../a", "/a/..", "//b", "/a/./b", "/a/", "/x\0y", "/x\\y", "/temp ",
        ] {
            assert!(checked_parent(bad).is_err(), "accepted {bad:?}");
        }
    }
}
