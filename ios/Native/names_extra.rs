
// ---- Added by this project (Apache-2.0). Everything above is the upstream file, unchanged. ----

/// Every app the owner could open, for matching in Swift: [{"id":…,"name":…}].
/// # Safety
/// As flight_names_load. Free the answer with rr_string_free. Null when the phone didn't answer.
#[no_mangle]
pub unsafe extern "C" fn phone_apps_list(names: *mut FlightNames, device: *mut RRDevice) -> *mut c_char {
    if !unsafe { flight_names_load(names, device) } { return std::ptr::null_mut() }
    let Some(names) = (unsafe { names.as_ref() }) else { return std::ptr::null_mut() };
    let kept = names.0.lock().unwrap_or_else(|e| e.into_inner());
    let rows = kept.as_ref().map_or(&[][..], |(_, list)| list.as_slice()).iter()
        .map(|(name, id, _)| format!(r#"{{"id":{},"name":{}}}"#, quoted(id), quoted(name)))
        .collect::<Vec<_>>().join(",");
    c_string(format!("[{rows}]"))
}

/// The app that a process belongs to: its bundle id, "home" for the Home Screen, null when that can't be told.
/// # Safety
/// Both handles are live. Free the answer with rr_string_free.
#[no_mangle]
pub unsafe extern "C" fn phone_app_of(names: *mut FlightNames, device: *mut RRDevice, pid: i32) -> *mut c_char {
    if !unsafe { flight_names_load(names, device) } { return std::ptr::null_mut() }
    let (Some(names), Some(device)) = (unsafe { names.as_ref() }, unsafe { device.as_ref() }) else { return std::ptr::null_mut() };
    let Some(path) = u32::try_from(pid).ok().and_then(|pid| program(device, pid)) else { return std::ptr::null_mut() };
    let kept = names.0.lock().unwrap_or_else(|e| e.into_inner());
    match place(kept.as_ref().map_or(&[], |(_, apps)| apps.as_slice()), &path) {
        Some(Place::Home) => c_string("home".into()),
        Some(Place::App(id)) => c_string(id),
        None => std::ptr::null_mut(),
    }
}

/// The process that draws the Home Screen and every alert of iOS. 0 when it wasn't found.
/// # Safety
/// The device is live.
#[no_mangle]
pub unsafe extern "C" fn phone_springboard(device: *mut RRDevice) -> i32 {
    let Some(device) = (unsafe { device.as_ref() }) else { return 0 };
    ask(device, 2500, |mut handle, mut handshake| async move {
        let mut apps = AppServiceClient::connect_rsd(&mut handle, &mut handshake).await.ok()?;
        let all = apps.list_processes().await.ok()?;
        all.into_iter()
            .find(|p| p.executable_url.as_ref().and_then(|u| file_path(&u.relative)).is_some_and(|path| place(&[], &path) == Some(Place::Home)))
            .and_then(|p| i32::try_from(p.pid).ok())
    }).unwrap_or(0)
}

/// A PNG of the lit screen. It doesn't hold the device, so a tap never waits for a picture.
/// # Safety
/// The device is live and `length` writable. Free with rr_bytes_free.
#[no_mangle]
pub unsafe extern "C" fn phone_screenshot_read(device: *mut RRDevice, timeout_ms: u32, length: *mut usize) -> *mut u8 {
    let (Some(device), false) = (unsafe { device.as_ref() }, length.is_null()) else { return std::ptr::null_mut() };
    let shown = device.link.lock().unwrap_or_else(|e| e.into_inner()).shown.clone();
    let png = ask(device, u64::from(timeout_ms.min(20_000)), |mut handle, mut handshake| async move {
        let mut capture = ScreenCaptureServiceClient::connect_rsd(&mut handle, &mut handshake).await.ok()?;
        capture.take_screenshot(shown.as_deref(), ImageFormat::Png).await.ok()
    });
    let Some(png) = png else { return std::ptr::null_mut() };
    let png = png.into_boxed_slice();
    unsafe { *length = png.len() };
    Box::into_raw(png) as *mut u8
}

/// Command-A: marks everything in the field that has the keyboard, so that a paste replaces it.
/// # Safety
/// The device is live. Free the answer with rr_string_free.
#[no_mangle]
pub unsafe extern "C" fn phone_select_all(device: *mut RRDevice) -> *mut c_char {
    const KEY_A: u64 = 0x04;
    let Some(device) = (unsafe { device.as_ref() }) else { return std::ptr::null_mut() };
    let sent = with_room(|| {
        let mut link = device.link.lock().unwrap_or_else(|e| e.into_inner());
        if link.stop.raised() { return Err(STOPPED.into()) }
        let steps = [
            Step::Key(LEFT_COMMAND, ButtonState::Down), Step::Key(KEY_A, ButtonState::Down), Step::Wait(20),
            Step::Key(KEY_A, ButtonState::Up), Step::Key(LEFT_COMMAND, ButtonState::Up),
        ];
        device.runtime.block_on(async {
            tokio::time::timeout(Duration::from_secs(3), press(&mut link, &steps)).await.unwrap_or_else(|_| Err("timed out".into()))
        })
    });
    c_string(match sent { Ok(()) => r#"{"ok":true}"#.into(), Err(why) => failure(&why) })
}
