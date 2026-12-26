use aes_gcm::aead::{Aead, KeyInit};
use aes_gcm::{Aes256Gcm, Nonce};
use base64::engine::general_purpose::STANDARD;
use base64::Engine;
use jni::objects::{JByteArray, JClass, JString};
use jni::sys::{jdouble, jstring};
use jni::JNIEnv;
use sha2::{Digest, Sha256};

pub fn sha256_hex_bytes(data: &[u8]) -> String {
    let digest = Sha256::digest(data);
    let mut out = String::with_capacity(64);
    for b in digest {
        out.push_str(&format!("{:02x}", b));
    }
    out
}

pub fn aes256_encrypt_text(plain_text: &str, passphrase: &str) -> Result<String, &'static str> {
    if passphrase.len() < 6 {
        return Err("Passphrase must be at least 6 characters");
    }
    let key_hash = Sha256::digest(passphrase.as_bytes());
    let cipher = Aes256Gcm::new_from_slice(&key_hash).map_err(|_| "Key init failed")?;
    let mut iv = [0u8; 12];
    getrandom::getrandom(&mut iv).map_err(|_| "CSPRNG failure")?;
    let nonce = Nonce::from_slice(&iv);
    let encrypted = cipher
        .encrypt(nonce, plain_text.as_bytes())
        .map_err(|_| "Encryption failure")?;
    let mut combined = Vec::with_capacity(12 + encrypted.len());
    combined.extend_from_slice(&iv);
    combined.extend_from_slice(&encrypted);
    Ok(STANDARD.encode(&combined))
}

pub fn aes256_decrypt_text(cipher_b64: &str, passphrase: &str) -> Result<String, &'static str> {
    let raw = STANDARD
        .decode(cipher_b64.trim())
        .map_err(|_| "Invalid Base64 ciphertext")?;
    if raw.len() <= 13 {
        return Err("Ciphertext too short");
    }
    let (iv, body) = raw.split_at(12);
    let key_hash = Sha256::digest(passphrase.as_bytes());
    let cipher = Aes256Gcm::new_from_slice(&key_hash).map_err(|_| "Key init failed")?;
    let nonce = Nonce::from_slice(iv);
    let plain = cipher
        .decrypt(nonce, body)
        .map_err(|_| "Decryption or authentication failed")?;
    String::from_utf8(plain).map_err(|_| "Invalid UTF-8 plaintext")
}

pub fn password_entropy_bits(password: &str) -> f64 {
    if password.is_empty() {
        return 0.0;
    }
    let mut pool = 0u32;
    if password.chars().any(|c| c.is_ascii_lowercase()) {
        pool += 26;
    }
    if password.chars().any(|c| c.is_ascii_uppercase()) {
        pool += 26;
    }
    if password.chars().any(|c| c.is_ascii_digit()) {
        pool += 10;
    }
    if password.chars().any(|c| !c.is_alphanumeric()) {
        pool += 32;
    }
    let char_count = password.chars().count() as f64;
    let raw = char_count * (pool.max(1) as f64).log2();
    (raw * 10.0).trunc() / 10.0
}

#[no_mangle]
pub extern "system" fn Java_com_jarvis_mobile_nativecore_JarvisRustEngine_nativeSha256Bytes<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    data: JByteArray<'local>,
) -> jstring {
    let hex = match env.convert_byte_array(&data) {
        Ok(bytes) => sha256_hex_bytes(&bytes),
        Err(_) => String::new(),
    };
    env.new_string(hex)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_jarvis_mobile_nativecore_JarvisRustEngine_nativeAesEncryptText<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    plain: JString<'local>,
    passphrase: JString<'local>,
) -> jstring {
    let plain_s: String = env.get_string(&plain).map(Into::into).unwrap_or_default();
    let pass_s: String = env.get_string(&passphrase).map(Into::into).unwrap_or_default();
    let out = match aes256_encrypt_text(&plain_s, &pass_s) {
        Ok(ct) => ct,
        Err(e) => format!("ERR:{e}"),
    };
    env.new_string(out)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_jarvis_mobile_nativecore_JarvisRustEngine_nativeAesDecryptText<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    cipher_b64: JString<'local>,
    passphrase: JString<'local>,
) -> jstring {
    let ct_s: String = env.get_string(&cipher_b64).map(Into::into).unwrap_or_default();
    let pass_s: String = env.get_string(&passphrase).map(Into::into).unwrap_or_default();
    let out = match aes256_decrypt_text(&ct_s, &pass_s) {
        Ok(pt) => pt,
        Err(e) => format!("ERR:{e}"),
    };
    env.new_string(out)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_jarvis_mobile_nativecore_JarvisRustEngine_nativePasswordEntropyBits<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    password: JString<'local>,
) -> jdouble {
    let pw: String = env.get_string(&password).map(Into::into).unwrap_or_default();
    password_entropy_bits(&pw)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn verifies_sha256_known_vector() {
        assert_eq!(sha256_hex_bytes(b"jarvis").len(), 64);
        assert_eq!(
            sha256_hex_bytes(b"abc"),
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        );
    }

    #[test]
    fn verifies_aes256_roundtrip_and_entropy() {
        let ct = aes256_encrypt_text("IronShield Vault Secret", "passphrase-omega").unwrap();
        let pt = aes256_decrypt_text(&ct, "passphrase-omega").unwrap();
        assert_eq!(pt, "IronShield Vault Secret");
        assert!(password_entropy_bits("abc") < 20.0);
        assert!(password_entropy_bits("J@rv1s!Om3gA#2026$Lab") >= 80.0);
    }
}
