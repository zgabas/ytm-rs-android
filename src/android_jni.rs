use std::collections::HashMap;
use std::sync::atomic::{AtomicI64, AtomicUsize, Ordering};
use std::sync::{Arc, LazyLock, Mutex};
use std::time::Duration;

use crossbeam_channel::Sender;
use jni::objects::{JClass, JFloatArray, JObject, JString, JValue};
use jni::sys::{jboolean, jint, jlong};
use jni::{JNIEnv, JavaVM};

use crate::login::Outcome;
use crate::media::{Direct, MediaControlEvent, MediaPosition};

type LoginCallback = Box<dyn FnOnce(Outcome) + Send + 'static>;

struct MediaSink {
    tx: Sender<MediaControlEvent>,
    direct: Direct,
    wake: Arc<dyn Fn() + Send + Sync>,
}

static NEXT_ID: AtomicI64 = AtomicI64::new(1);
static CALLBACKS: LazyLock<Mutex<HashMap<i64, LoginCallback>>> = LazyLock::new(Default::default);
static CACHED_INSETS: LazyLock<Mutex<(f32, f32)>> = LazyLock::new(|| Mutex::new((28.0, 16.0)));
static MEDIA_SINK: LazyLock<Mutex<Option<MediaSink>>> = LazyLock::new(Default::default);
static PENDING_LIKE_TOGGLES: AtomicUsize = AtomicUsize::new(0);
static PENDING_INSTALL_ERROR: LazyLock<Mutex<Option<String>>> = LazyLock::new(Default::default);

fn with_bridge_class<T>(
    f: impl for<'a> FnOnce(&mut JNIEnv<'a>, &JObject<'a>, JClass<'a>) -> anyhow::Result<T>,
) -> anyhow::Result<T> {
    let ctx = ndk_context::android_context();
    let vm = unsafe { JavaVM::from_raw(ctx.vm().cast()) }?;
    let mut env = vm.attach_current_thread()?;
    let activity = unsafe { JObject::from_raw(ctx.context().cast()) };

    let loader = env
        .call_method(&activity, "getClassLoader", "()Ljava/lang/ClassLoader;", &[])?
        .l()?;
    let class_name = env.new_string("com.grapedjuice.ytmrs.AndroidBridge")?;
    let cls_obj = env
        .call_method(
            &loader,
            "loadClass",
            "(Ljava/lang/String;)Ljava/lang/Class;",
            &[JValue::Object(&class_name)],
        )?
        .l()?;
    let cls = JClass::from(cls_obj);
    let result = f(&mut env, &activity, cls);
    if result.is_err() && env.exception_check().unwrap_or(false) {
        let _ = env.exception_describe();
        let _ = env.exception_clear();
    }
    // Keep the borrowed global Context reference alive; avoid Drop deleting it.
    std::mem::forget(activity);
    result
}

pub fn refresh_system_insets() -> (f32, f32) {
    let res = with_bridge_class(|env, context, cls| {
        let arr_obj = env
            .call_static_method(
                cls,
                "getSystemInsetsDp",
                "(Landroid/content/Context;)[F",
                &[JValue::Object(context)],
            )?
            .l()?;
        let arr = JFloatArray::from(arr_obj);
        let mut buf = [0.0f32; 2];
        env.get_float_array_region(&arr, 0, &mut buf)?;
        Ok((buf[0].clamp(0.0, 96.0), buf[1].clamp(0.0, 96.0)))
    });
    match res {
        Ok(insets) => {
            *CACHED_INSETS.lock().unwrap() = insets;
            insets
        }
        Err(e) => {
            log::warn!("android_jni: getSystemInsetsDp failed: {e:#}");
            *CACHED_INSETS.lock().unwrap()
        }
    }
}

pub fn system_insets() -> (f32, f32) {
    *CACHED_INSETS.lock().unwrap()
}

pub fn open_login_webview(
    url: &str,
    home_url: &str,
    cookie_name: &str,
    title: &str,
    done: LoginCallback,
) {
    let id = NEXT_ID.fetch_add(1, Ordering::Relaxed);
    CALLBACKS.lock().unwrap().insert(id, done);

    let res = with_bridge_class(|env, context, cls| {
        let j_url = env.new_string(url)?;
        let j_home = env.new_string(home_url)?;
        let j_cookie = env.new_string(cookie_name)?;
        let j_title = env.new_string(title)?;
        env.call_static_method(
            cls,
            "openLoginWebView",
            "(Landroid/content/Context;JLjava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)V",
            &[
                JValue::Object(context),
                JValue::Long(id as jlong),
                JValue::Object(&j_url),
                JValue::Object(&j_home),
                JValue::Object(&j_cookie),
                JValue::Object(&j_title),
            ],
        )?;
        Ok(())
    });

    if let Err(e) = res {
        log::error!("android_jni: openLoginWebView failed: {e:#}");
        if let Some(cb) = CALLBACKS.lock().unwrap().remove(&id) {
            cb(Outcome::Failed(format!("WebView failed to open: {e}")));
        }
    }
}

pub fn clear_webview_cookies() {
    if let Err(e) = with_bridge_class(|env, _activity, cls| {
        env.call_static_method(cls, "clearWebViewCookies", "()V", &[])?;
        Ok(())
    }) {
        log::warn!("android_jni: clearWebViewCookies failed: {e:#}");
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_grapedjuice_ytmrs_AndroidBridge_nativeOnLoginResult<'local>(
    mut env: JNIEnv<'local>,
    _cls: JClass<'local>,
    callback_id: jlong,
    status: jint,
    value: JString<'local>,
) {
    let text = env
        .get_string(&value)
        .map(|s| s.to_string_lossy().into_owned())
        .unwrap_or_default();
    if let Some(cb) = CALLBACKS.lock().unwrap().remove(&(callback_id as i64)) {
        let outcome = match status {
            0 => Outcome::Cookie(text),
            1 => Outcome::Cancelled,
            _ => Outcome::Failed(if text.is_empty() { "Sign-in failed".to_owned() } else { text }),
        };
        cb(outcome);
    }
}

pub fn register_media_sink(tx: Sender<MediaControlEvent>, direct: Direct, wake: Arc<dyn Fn() + Send + Sync>) {
    *MEDIA_SINK.lock().unwrap() = Some(MediaSink { tx, direct, wake });
}

pub fn take_media_like_toggles() -> usize {
    PENDING_LIKE_TOGGLES.swap(0, Ordering::Relaxed)
}

pub fn media_set_enabled(enabled: bool) {
    if let Err(e) = with_bridge_class(|env, context, cls| {
        env.call_static_method(
            cls,
            "setMediaEnabled",
            "(Landroid/content/Context;Z)V",
            &[JValue::Object(context), JValue::Bool(jboolean::from(enabled))],
        )?;
        Ok(())
    }) {
        log::warn!("android_jni: setMediaEnabled failed: {e:#}");
    }
}

pub fn stop_media_service() {
    if let Err(e) = with_bridge_class(|env, context, cls| {
        env.call_static_method(
            cls,
            "stopMediaService",
            "(Landroid/content/Context;)V",
            &[JValue::Object(context)],
        )?;
        Ok(())
    }) {
        log::warn!("android_jni: stopMediaService failed: {e:#}");
    }
}

pub fn media_update_metadata(title: &str, artist: &str, album: &str, cover_path: &str, duration_ms: i64) {
    if let Err(e) = with_bridge_class(|env, context, cls| {
        let j_title = env.new_string(title)?;
        let j_artist = env.new_string(artist)?;
        let j_album = env.new_string(album)?;
        let j_cover = env.new_string(cover_path)?;
        env.call_static_method(
            cls,
            "updateMediaMetadata",
            "(Landroid/content/Context;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;J)V",
            &[
                JValue::Object(context),
                JValue::Object(&j_title),
                JValue::Object(&j_artist),
                JValue::Object(&j_album),
                JValue::Object(&j_cover),
                JValue::Long(duration_ms as jlong),
            ],
        )?;
        Ok(())
    }) {
        log::warn!("android_jni: updateMediaMetadata failed: {e:#}");
    }
}

pub fn media_update_cover(cover_path: &str) {
    if let Err(e) = with_bridge_class(|env, context, cls| {
        let j_cover = env.new_string(cover_path)?;
        env.call_static_method(
            cls,
            "updateMediaCover",
            "(Landroid/content/Context;Ljava/lang/String;)V",
            &[JValue::Object(context), JValue::Object(&j_cover)],
        )?;
        Ok(())
    }) {
        log::warn!("android_jni: updateMediaCover failed: {e:#}");
    }
}

pub fn media_update_playback(playing: bool, loading: bool, pos_ms: i64, duration_ms: i64, liked: bool) {
    if let Err(e) = with_bridge_class(|env, context, cls| {
        env.call_static_method(
            cls,
            "updateMediaPlayback",
            "(Landroid/content/Context;ZZJJZ)V",
            &[
                JValue::Object(context),
                JValue::Bool(jboolean::from(playing)),
                JValue::Bool(jboolean::from(loading)),
                JValue::Long(pos_ms as jlong),
                JValue::Long(duration_ms as jlong),
                JValue::Bool(jboolean::from(liked)),
            ],
        )?;
        Ok(())
    }) {
        log::warn!("android_jni: updateMediaPlayback failed: {e:#}");
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_grapedjuice_ytmrs_AndroidBridge_nativeOnMediaEvent<'local>(
    _env: JNIEnv<'local>,
    _cls: JClass<'local>,
    kind: jint,
    arg: jlong,
) {
    let sink_guard = MEDIA_SINK.lock().unwrap();
    let Some(sink) = sink_guard.as_ref() else {
        return;
    };
    let ev = match kind {
        0 => MediaControlEvent::Play,
        1 => MediaControlEvent::Pause,
        2 => MediaControlEvent::Toggle,
        3 => MediaControlEvent::Next,
        4 => MediaControlEvent::Previous,
        5 => MediaControlEvent::SetPosition(MediaPosition(Duration::from_millis((arg.max(0)) as u64))),
        6 => {
            PENDING_LIKE_TOGGLES.fetch_add(1, Ordering::Relaxed);
            (sink.wake)();
            return;
        }
        _ => return,
    };
    if !sink.direct.handle_direct(&ev) {
        let _ = sink.tx.send(ev);
    }
    (sink.wake)();
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum ApkInstallStatus {
    Started,
    NeedsPermission,
    Failed,
}

pub fn install_apk(path: &std::path::Path) -> ApkInstallStatus {
    let Some(path_str) = path.to_str() else {
        return ApkInstallStatus::Failed;
    };
    let res = with_bridge_class(|env, context, cls| {
        let j_path = env.new_string(path_str)?;
        let code = env
            .call_static_method(
                cls,
                "installApk",
                "(Landroid/content/Context;Ljava/lang/String;)I",
                &[JValue::Object(context), JValue::Object(&j_path)],
            )?
            .i()?;
        Ok(code)
    });
    match res {
        Ok(0) => ApkInstallStatus::Started,
        Ok(1) => ApkInstallStatus::NeedsPermission,
        Ok(code) => {
            log::warn!("android_jni: installApk returned unexpected code {code}");
            ApkInstallStatus::Failed
        }
        Err(e) => {
            log::warn!("android_jni: installApk failed: {e:#}");
            ApkInstallStatus::Failed
        }
    }
}

pub fn take_update_install_error() -> Option<String> {
    PENDING_INSTALL_ERROR.lock().unwrap().take()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_grapedjuice_ytmrs_AndroidBridge_nativeOnUpdateInstallError<'local>(
    mut env: JNIEnv<'local>,
    _cls: JClass<'local>,
    status: jint,
    message: JString<'local>,
) {
    let text = env
        .get_string(&message)
        .map(|s| s.to_string_lossy().into_owned())
        .unwrap_or_default();
    let msg = if text.trim().is_empty() {
        format!("Android installer returned status {status}")
    } else {
        text
    };
    *PENDING_INSTALL_ERROR.lock().unwrap() = Some(msg);
    if let Some(sink) = MEDIA_SINK.lock().unwrap().as_ref() {
        (sink.wake)();
    }
}
