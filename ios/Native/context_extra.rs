
// ---- Added by this project (Apache-2.0). Everything above is the upstream file, unchanged. ----
// Reads the elements of the app in front, and of the alerts iOS puts over it. It shares the one accessibility
// session that flight_context_read uses, because iOS serves a single client at a time.
use ictl_ax::{tree::trait_bit, Element, WalkCutoff};

/// XCUIElementTypeSecureTextField. Its content never leaves this function.
const SECURE_FIELD: i64 = 50;

fn element_json(e: &Element) -> String {
    let frame = match e.frame {
        Some((x, y, w, h)) if [x, y, w, h].iter().all(|v| v.is_finite()) => format!("[{x:.1},{y:.1},{w:.1},{h:.1}]"),
        _ => "null".into(),
    };
    let parent = e.parent.map_or("null".into(), |p| p.to_string());
    let value = if e.xc_type == SECURE_FIELD { "" } else { &e.value };
    format!(
        r#"{{"parent":{parent},"type":{},"traits":{},"label":{},"value":{},"hint":{},"id":{},"enabled":{},"selected":{},"focused":{},"frame":{frame}}}"#,
        e.xc_type, e.traits, quoted(&e.label), quoted(value), quoted(&e.placeholder), quoted(&e.identifier),
        e.enabled, e.selected, e.focused
    )
}

fn rows(found: &[Element]) -> String {
    found.iter().map(element_json).collect::<Vec<_>>().join(",")
}

async fn walk(state: &mut State, limit: usize, springboard: i64, budget: Duration) -> Status<String> {
    let until = Instant::now() + budget;
    let left = || until.saturating_duration_since(Instant::now());
    read(state, budget).await?; // opens or renews the session
    let ax = state.ax.as_ref().ok_or("ax-closed")?;
    let front = ax.frontmost_app_within(left()).await.map_err(|_| "foreground")?;
    // The alerts first: while iOS asks a question, the app under it may not answer.
    let mut over = Vec::new();
    if springboard > 0 && springboard != front.pid {
        if let Ok(root) = ax.app_object_within(springboard, left().min(Duration::from_millis(700))).await {
            let time = left().min(Duration::from_millis(1500));
            if let Ok((found, _)) = ax.walk_report(root, 80, time, trait_bit::STATUS_BAR).await { over = found; }
        }
    }
    let (found, cut) = ax.walk_report(front, limit, left(), trait_bit::STATUS_BAR).await.map_err(|_| "walk")?;
    let cut = match cut {
        None => "",
        Some(WalkCutoff::ElementLimit) => "limit",
        Some(WalkCutoff::Timeout) => "timeout",
        Some(WalkCutoff::DepthLimit) => "depth",
        Some(WalkCutoff::Unreadable) => "unreadable",
    };
    Ok(format!(r#"{{"ok":true,"pid":{},"cut":"{cut}","elements":[{}],"over":[{}]}}"#, front.pid, rows(&found), rows(&over)))
}

/// # Safety
/// Both handles are live and for the same connection. One read at a time; inputs may run meanwhile.
/// `springboard` is the process that draws alerts, or 0 to leave them out. Free the answer with rr_string_free.
#[no_mangle]
pub unsafe extern "C" fn phone_elements_read(
    ctx: *mut FlightContext, dev: *mut RRDevice, springboard: i32, limit: u32, timeout_ms: u32,
) -> *mut c_char {
    let (Some(ctx), Some(device)) = (unsafe { ctx.as_ref() }, unsafe { dev.as_ref() }) else { return error("invalid") };
    let budget = Duration::from_millis(u64::from(timeout_ms.min(8000)));
    let limit = limit.clamp(1, 600) as usize;
    let start = Instant::now();
    let answer = with_room(|| {
        let mut state = ctx.0.try_lock().map_err(|_| "busy".to_owned())?;
        let key = std::ptr::from_ref(device) as usize;
        if state.way.as_ref().is_some_and(|way| way.device != key) { return Err("connection-changed".into()) }
        if state.way.is_none() {
            state.way = Some(way(&device.link.lock().unwrap_or_else(|e| e.into_inner()), key)?);
        }
        let rest = budget.checked_sub(start.elapsed()).ok_or("timeout")?;
        device.runtime.block_on(async {
            tokio::time::timeout(rest, walk(&mut state, limit, i64::from(springboard), rest))
                .await.map_err(|_| "timeout")?.map_err(str::to_owned)
        })
    });
    match answer { Ok(json) => c_string(json), Err(reason) => error(&reason) }
}

#[cfg(test)]
mod phone_tests {
    use super::*;

    #[test]
    fn a_password_never_crosses_the_border() {
        let mut e = Element { label: "密码".into(), value: "hunter2".into(), xc_type: SECURE_FIELD, ..Element::default() };
        assert!(!element_json(&e).contains("hunter2"));
        e.xc_type = 49;
        assert!(element_json(&e).contains("hunter2"));
    }

    #[test]
    fn odd_texts_and_frames_stay_valid_json() {
        let e = Element { label: "a\"b\\c\n👍".into(), frame: Some((0.0, f64::NAN, 1.0, 2.0)), ..Element::default() };
        let json = element_json(&e);
        assert!(json.contains(r#""label":"a\"b\\c\u000a👍""#), "{json}");
        assert!(json.contains(r#""frame":null"#), "{json}");
    }
}
