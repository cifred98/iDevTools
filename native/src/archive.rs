// Display references without instantiating archived classes or recursively following cycles.
use super::*;
use plist::Value as P;

fn brief(value: &P, depth: usize) -> Value {
    match value {
        P::Uid(id) => json!(format!("Object #{}", id.get())),
        P::Data(data) => json!(format!("{} bytes", data.len())),
        P::String(s) => json!(s.chars().take(500).collect::<String>()),
        P::Array(items) if depth > 0 => json!(items
            .iter()
            .take(64)
            .map(|v| brief(v, depth - 1))
            .collect::<Vec<_>>()),
        P::Dictionary(items) if depth > 0 => {
            let mut out = json!({});
            for (k, v) in items.iter().take(64) {
                out[k.chars().take(128).collect::<String>()] = brief(v, depth - 1);
            }
            out
        }
        P::Array(items) => json!(format!("{} items", items.len())),
        P::Dictionary(items) => json!(format!("{} fields", items.len())),
        _ => json!(value),
    }
}

pub fn inspect(doc: &P, offset: usize) -> ResultBox<Value> {
    let d = doc.as_dictionary().ok_or("Expected archive")?;
    let objects = d
        .get("$objects")
        .and_then(P::as_array)
        .ok_or("Missing objects")?;
    let mut list = Vec::new();
    for (i, obj) in objects.iter().enumerate().skip(offset).take(16) {
        let class = obj
            .as_dictionary()
            .and_then(|m| m.get("$class"))
            .and_then(P::as_uid)
            .and_then(|id| objects.get(id.get() as usize))
            .and_then(P::as_dictionary)
            .and_then(|c| c.get("$classname"))
            .and_then(P::as_string);
        list.push(json!({"index":i,"class":class,"value":brief(obj,2)}));
    }
    Ok(json!({"count":objects.len(),"objects":list,"top":d.get("$top").map(|v|brief(v,1))}))
}

pub fn metadata(raw: &[u8]) -> ResultBox<Value> {
    let doc = P::from_reader(std::io::Cursor::new(raw))?;
    let dict = doc.as_dictionary().ok_or("Missing record")?;
    let root = dict
        .get("$top")
        .and_then(P::as_dictionary)
        .and_then(|d| d.get("root"))
        .and_then(P::as_uid);
    let obj = root
        .and_then(|id| {
            dict.get("$objects")?
                .as_array()?
                .get(id.get() as usize)?
                .as_dictionary()
        })
        .unwrap_or(dict);
    let mut out = json!({});
    for key in ["Size", "LastModified", "Birth", "Mode"] {
        if let Some(n) = obj.get(key).and_then(P::as_unsigned_integer) {
            out[key] = json!(n)
        }
    }
    Ok(out)
}
