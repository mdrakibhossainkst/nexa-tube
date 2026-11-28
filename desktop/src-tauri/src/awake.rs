//! Keep the screen on and the computer awake while a VIDEO plays (owner rule, 1.0.4).
//! Audio-only / music does not keep the screen on. One worker thread owns the OS request
//! (Windows SetThreadExecutionState is per thread, so it must be set and cleared on the same
//! thread); the UI only sends on/off.
use std::sync::mpsc::{channel, Sender};
use std::sync::{Mutex, OnceLock};

static TX: OnceLock<Mutex<Sender<bool>>> = OnceLock::new();

fn sender() -> &'static Mutex<Sender<bool>> {
    TX.get_or_init(|| {
        let (tx, rx) = channel::<bool>();
        std::thread::Builder::new()
            .name("nexa-keep-awake".into())
            .spawn(move || {
                let mut guard: Option<Box<dyn std::any::Any>> = None;
                while let Ok(on) = rx.recv() {
                    if on && guard.is_none() {
                        match keepawake::Builder::default()
                            .display(true)
                            .idle(true)
                            .reason("Playing a video")
                            .app_name("NexaTube")
                            .app_reverse_domain("com.nexa.tube.desktop")
                            .create()
                        {
                            Ok(g) => guard = Some(Box::new(g)),
                            Err(e) => eprintln!("keep-awake failed: {e}"),
                        }
                    } else if !on {
                        guard = None; // dropping the guard gives the normal screen timeout back
                    }
                }
            })
            .expect("keep-awake thread");
        Mutex::new(tx)
    })
}

#[tauri::command]
pub fn keep_awake(on: bool) {
    if let Ok(tx) = sender().lock() {
        let _ = tx.send(on);
    }
}
