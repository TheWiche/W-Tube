use adblock::engine::Engine;
use adblock::request::Request;
use jni::objects::{JClass, JString};
use jni::sys::{jboolean, jlong, jstring, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;

struct NativeAdblockState {
    engine: Engine,
    rule_count: usize,
}

const _: fn() = || {
    fn assert_send_sync<T: Send + Sync>() {}
    assert_send_sync::<NativeAdblockState>();
};

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::Arc;
    use std::thread;

    #[test]
    fn engine_is_thread_safe_under_concurrent_checks() {
        let engine = Arc::new(Engine::new_with_list_text("||doubleclick.net^\n||youtube.com/pagead/\n"));
        let mut handles = Vec::new();
        for _ in 0..8 {
            let eng = Arc::clone(&engine);
            handles.push(thread::spawn(move || {
                for _ in 0..200 {
                    let req = Request::new(
                        "https://googleads.g.doubleclick.net/pagead/id",
                        "https://www.youtube.com/tv",
                        "xhr",
                        "GET",
                    )
                    .unwrap();
                    assert!(eng.check_network_request(&req).should_block());
                }
            }));
        }
        for h in handles {
            h.join().unwrap();
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_wtube_lite_adblock_AdblockRustEngine_nativeCreate(
    mut env: JNIEnv,
    _class: JClass,
    raw_rules: JString,
) -> jlong {
    let rules_text: String = match env.get_string(&raw_rules) {
        Ok(s) => s.into(),
        Err(_) => return 0,
    };

    let count = rules_text
        .lines()
        .map(str::trim)
        .filter(|line| !line.is_empty() && !line.starts_with('!') && !line.starts_with('['))
        .count();

    let engine = Engine::new_with_list_text(rules_text);
    let boxed = Box::new(NativeAdblockState {
        engine,
        rule_count: count,
    });
    Box::into_raw(boxed) as jlong
}

#[no_mangle]
pub extern "system" fn Java_com_wtube_lite_adblock_AdblockRustEngine_nativeShouldBlock(
    mut env: JNIEnv,
    _class: JClass,
    ptr: jlong,
    url: JString,
    source_url: JString,
    request_type: JString,
    method: JString,
) -> jboolean {
    if ptr == 0 {
        return JNI_FALSE;
    }
    let state = unsafe { &*(ptr as *const NativeAdblockState) };

    let url_str: String = match env.get_string(&url) {
        Ok(s) => s.into(),
        Err(_) => return JNI_FALSE,
    };
    let source_str: String = match env.get_string(&source_url) {
        Ok(s) => s.into(),
        Err(_) => String::new(),
    };
    let type_str: String = match env.get_string(&request_type) {
        Ok(s) => s.into(),
        Err(_) => String::from("other"),
    };
    let method_str: String = match env.get_string(&method) {
        Ok(s) => s.into(),
        Err(_) => String::from("GET"),
    };

    let req = match Request::new(&url_str, &source_str, &type_str, &method_str) {
        Ok(r) => r,
        Err(_) => return JNI_FALSE,
    };

    let res = state.engine.check_network_request(&req);
    if res.should_block() {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_com_wtube_lite_adblock_AdblockRustEngine_nativeCosmeticCss(
    mut env: JNIEnv,
    _class: JClass,
    ptr: jlong,
    url: JString,
) -> jstring {
    if ptr == 0 {
        return std::ptr::null_mut();
    }
    let state = unsafe { &*(ptr as *const NativeAdblockState) };
    let url_str: String = match env.get_string(&url) {
        Ok(s) => s.into(),
        Err(_) => return std::ptr::null_mut(),
    };

    let resources = state.engine.url_cosmetic_resources(&url_str);
    if resources.hide_selectors.is_empty() {
        return env
            .new_string("")
            .map(|s| s.into_raw())
            .unwrap_or(std::ptr::null_mut());
    }

    let mut selectors: Vec<&str> = resources.hide_selectors.iter().map(String::as_str).collect();
    selectors.sort_unstable();
    let css = format!(
        "{}{{display:none!important;visibility:hidden!important;height:0!important;}}",
        selectors.join(",")
    );

    env.new_string(css)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_wtube_lite_adblock_AdblockRustEngine_nativeRuleCount(
    _env: JNIEnv,
    _class: JClass,
    ptr: jlong,
) -> jlong {
    if ptr == 0 {
        return 0;
    }
    let state = unsafe { &*(ptr as *const NativeAdblockState) };
    state.rule_count as jlong
}

#[no_mangle]
pub extern "system" fn Java_com_wtube_lite_adblock_AdblockRustEngine_nativeDestroy(
    _env: JNIEnv,
    _class: JClass,
    ptr: jlong,
) {
    if ptr != 0 {
        unsafe {
            drop(Box::from_raw(ptr as *mut NativeAdblockState));
        }
    }
}
