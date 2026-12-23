//! Библиотека, открытая системой: Windows и всё, где есть `dlopen`.

use std::ffi::c_void;

pub struct Library(*mut c_void);

#[cfg(windows)]
mod system {
    use std::ffi::c_void;

    #[link(name = "kernel32")]
    unsafe extern "system" {
        pub fn LoadLibraryW(path: *const u16) -> *mut c_void;
        pub fn GetProcAddress(module: *mut c_void, name: *const u8) -> *mut c_void;
        pub fn FreeLibrary(module: *mut c_void) -> i32;
    }
}

#[cfg(windows)]
impl Library {
    pub fn open(path: &str) -> Result<Library, String> {
        let wide: Vec<u16> = path.encode_utf16().chain([0]).collect();
        let module = unsafe { system::LoadLibraryW(wide.as_ptr()) };
        if module.is_null() {
            // текст системной ошибки — на языке системы
            return Err(format!("{path}: {}", std::io::Error::last_os_error()));
        }
        Ok(Library(module))
    }

    /// `name` кончается нулём.
    pub fn find(&self, name: &[u8]) -> Option<*mut c_void> {
        let found = unsafe { system::GetProcAddress(self.0, name.as_ptr()) };
        (!found.is_null()).then_some(found)
    }
}

#[cfg(windows)]
impl Drop for Library {
    fn drop(&mut self) {
        unsafe { system::FreeLibrary(self.0) };
    }
}

#[cfg(unix)]
mod system {
    use std::ffi::{c_char, c_int, c_void};

    #[cfg_attr(target_os = "linux", link(name = "dl"))]
    unsafe extern "C" {
        pub fn dlopen(path: *const c_char, flags: c_int) -> *mut c_void;
        pub fn dlsym(module: *mut c_void, name: *const c_char) -> *mut c_void;
        pub fn dlclose(module: *mut c_void) -> c_int;
        pub fn dlerror() -> *const c_char;
    }

    /// Связать всё сразу и не показывать имена другим библиотекам: рядом может быть открыт прежний движок.
    #[cfg(target_os = "macos")]
    pub const FLAGS: c_int = 0x2 | 0x4;
    #[cfg(not(target_os = "macos"))]
    pub const FLAGS: c_int = 0x2;
}

#[cfg(unix)]
impl Library {
    pub fn open(path: &str) -> Result<Library, String> {
        let name = std::ffi::CString::new(path).map_err(|e| e.to_string())?;
        let module = unsafe { system::dlopen(name.as_ptr(), system::FLAGS) };
        if module.is_null() {
            let text = unsafe { system::dlerror() };
            let why = if text.is_null() { "не открывается".into() } else { unsafe { std::ffi::CStr::from_ptr(text) }.to_string_lossy() };
            return Err(format!("{path}: {why}"));
        }
        Ok(Library(module))
    }

    /// `name` кончается нулём.
    pub fn find(&self, name: &[u8]) -> Option<*mut c_void> {
        let found = unsafe { system::dlsym(self.0, name.as_ptr().cast()) };
        (!found.is_null()).then_some(found)
    }
}

#[cfg(unix)]
impl Drop for Library {
    fn drop(&mut self) {
        unsafe { system::dlclose(self.0) };
    }
}
