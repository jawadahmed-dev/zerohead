//! A bookmark of the system, which finds an app again after it was moved or renamed, also into
//! the Bin. It is made and followed here because the app only ever writes its path. Following it
//! asks the person nothing and mounts no disk, so an app on a disk that is not there is not found,
//! and then the disk itself decides (`missing`).
//!
//! The `unsafe` calls take only values that live longer than the call, and null where the system
//! allows it: for an error nobody reads, and for whether the bookmark is out of date.
#![allow(unsafe_code)]

use std::path::{Path, PathBuf};
use std::ptr::null_mut;

use objc2_core_foundation::{
    CFData, CFURL, CFURLBookmarkCreationOptions, CFURLBookmarkResolutionOptions,
};

/// Makes a bookmark of `path`, in hexadecimal digits.
pub(super) fn bookmark(path: &Path) -> Option<String> {
    let url = CFURL::from_file_path(path)?;
    // SAFETY: see above. No list of properties is given.
    let data = unsafe {
        CFURL::new_bookmark_data(
            None,
            Some(&url),
            CFURLBookmarkCreationOptions(0),
            None,
            None,
            null_mut(),
        )
    }?;
    Some(
        data.to_vec()
            .iter()
            .map(|byte| format!("{byte:02x}"))
            .collect(),
    )
}

/// Where the file of a bookmark is now. `None` when the system does not find it.
pub(super) fn follow(bookmark: &str) -> Option<PathBuf> {
    let digits = bookmark.as_bytes().chunks(2);
    let bytes = digits
        .map(|pair| u8::from_str_radix(std::str::from_utf8(pair).ok()?, 16).ok())
        .collect::<Option<Vec<u8>>>()?;
    let quietly = CFURLBookmarkResolutionOptions::CFURLBookmarkResolutionWithoutUIMask
        | CFURLBookmarkResolutionOptions::CFURLBookmarkResolutionWithoutMountingMask;
    // SAFETY: see above. No list of properties is given.
    let url = unsafe {
        CFURL::new_by_resolving_bookmark_data(
            None,
            Some(&CFData::from_bytes(&bytes)),
            quietly,
            None,
            None,
            null_mut(),
            null_mut(),
        )
    }?;
    url.to_file_path()
}
