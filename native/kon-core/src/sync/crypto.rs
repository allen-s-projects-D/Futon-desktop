//! Futon-compatible zero-knowledge sync cryptography.
//! Wire contract: Argon2id v=19 -> HKDF-SHA256(auth/enc) -> AES-256-GCM.
//! Snapshot bytes: FSK1 || 12-byte nonce || AES-GCM(Zstd(JSON)).

use crate::{KonError, Result};
use aes_gcm::{
    Aes256Gcm, Nonce,
    aead::{Aead, KeyInit, Payload},
};
use argon2::{Algorithm, Argon2, Params, Version};
use base64::{Engine as _, engine::general_purpose::STANDARD};
use hkdf::Hkdf;
use sha2::Sha256;
use std::io::Read;
use zeroize::{Zeroize, Zeroizing};

const KEY_BYTES: usize = 32;
const NONCE_BYTES: usize = 12;
const TAG_BYTES: usize = 16;
const SNAPSHOT_MAGIC: &[u8; 4] = b"FSK1";
const MAX_SNAPSHOT_PLAINTEXT: usize = 64 * 1024 * 1024;

pub const DEFAULT_KDF_MEMORY_KIB: u32 = 65_536;
pub const DEFAULT_KDF_ITERATIONS: u32 = 3;
pub const DEFAULT_KDF_PARALLELISM: u32 = 1;

#[derive(Zeroize)]
#[zeroize(drop)]
pub struct DerivedKeys {
    pub client_auth_key_base64: String,
    pub wrapping_key: [u8; KEY_BYTES],
}

pub struct SyncCrypto;

impl SyncCrypto {
    pub fn normalize_email(email: &str) -> String {
        email.trim().to_lowercase()
    }

    pub fn generate_kdf_salt_base64() -> Result<String> {
        let mut salt = [0_u8; 16];
        getrandom::fill(&mut salt).map_err(|_| KonError::Crypto)?;
        Ok(STANDARD.encode(salt))
    }

    pub fn generate_vault_key() -> Result<Zeroizing<[u8; KEY_BYTES]>> {
        let mut key = Zeroizing::new([0_u8; KEY_BYTES]);
        getrandom::fill(&mut *key).map_err(|_| KonError::Crypto)?;
        Ok(key)
    }

    pub fn derive_keys(
        password: &[u8],
        salt_base64: &str,
        memory_kib: u32,
        iterations: u32,
        parallelism: u32,
    ) -> Result<DerivedKeys> {
        if !(65_536..=524_288).contains(&memory_kib)
            || !(3..=32).contains(&iterations)
            || !(1..=8).contains(&parallelism)
        {
            return Err(KonError::InvalidConfiguration("unsupported Futon Argon2 parameters".into()));
        }

        let salt = STANDARD.decode(salt_base64)
            .map_err(|_| KonError::InvalidEncryptedData("invalid KDF salt".into()))?;
        if salt.len() < 16 {
            return Err(KonError::InvalidEncryptedData("KDF salt must contain at least 16 bytes".into()));
        }

        let params = Params::new(memory_kib, iterations, parallelism, Some(KEY_BYTES))
            .map_err(|_| KonError::InvalidConfiguration("invalid Argon2 parameters".into()))?;
        let argon2 = Argon2::new(Algorithm::Argon2id, Version::V0x13, params);
        let mut master_key = Zeroizing::new([0u8; KEY_BYTES]);
        argon2.hash_password_into(password, &salt, &mut *master_key)
            .map_err(|_| KonError::Crypto)?;

        let hkdf = Hkdf::<Sha256>::new(None, &*master_key);
        let mut auth_key = [0u8; KEY_BYTES];
        let mut wrapping_key = [0u8; KEY_BYTES];
        hkdf.expand(b"auth", &mut auth_key).map_err(|_| KonError::Crypto)?;
        hkdf.expand(b"enc", &mut wrapping_key).map_err(|_| KonError::Crypto)?;

        let result = DerivedKeys {
            client_auth_key_base64: STANDARD.encode(auth_key),
            wrapping_key,
        };
        auth_key.zeroize();
        Ok(result)
    }

    pub fn wrap_vault_key(
        wrapping_key: &[u8; KEY_BYTES],
        vault_key: &[u8; KEY_BYTES],
        aad_subject: &str,
    ) -> Result<String> {
        encrypt_envelope(
            wrapping_key,
            vault_key,
            format!("auth:vault_key:{aad_subject}").as_bytes(),
        )
    }

    pub fn unwrap_vault_key(
        wrapping_key: &[u8; KEY_BYTES],
        wrapped_vault_key: &str,
        user_id: &str,
        normalized_email: &str,
    ) -> Result<[u8; KEY_BYTES]> {
        let primary = format!("auth:vault_key:{user_id}");
        match decrypt_envelope(wrapping_key, wrapped_vault_key, primary.as_bytes()) {
            Ok(bytes) => bytes.try_into()
                .map_err(|_| KonError::InvalidEncryptedData("invalid vault key length".into())),
            Err(_) => {
                let fallback = format!("auth:vault_key:{}", Self::normalize_email(normalized_email));
                let bytes = decrypt_envelope(wrapping_key, wrapped_vault_key, fallback.as_bytes())?;
                bytes.try_into()
                    .map_err(|_| KonError::InvalidEncryptedData("invalid vault key length".into()))
            }
        }
    }

    pub fn encrypt_snapshot_blob(
        vault_key: &[u8; KEY_BYTES],
        snapshot_json: &[u8],
        user_id: &str,
    ) -> Result<Vec<u8>> {
        if snapshot_json.len() > MAX_SNAPSHOT_PLAINTEXT {
            return Err(KonError::PayloadTooLarge { limit: MAX_SNAPSHOT_PLAINTEXT });
        }
        let compressed = zstd::encode_all(snapshot_json, 3)?;
        let aad = format!("snapshot:v1:{user_id}");
        let nonce = fresh_nonce()?;
        let cipher = Aes256Gcm::new_from_slice(vault_key).map_err(|_| KonError::Crypto)?;
        let ciphertext = cipher.encrypt(
            Nonce::from_slice(&nonce),
            Payload { msg: &compressed, aad: aad.as_bytes() },
        ).map_err(|_| KonError::Crypto)?;

        let mut blob = Vec::with_capacity(SNAPSHOT_MAGIC.len() + NONCE_BYTES + ciphertext.len());
        blob.extend_from_slice(SNAPSHOT_MAGIC);
        blob.extend_from_slice(&nonce);
        blob.extend_from_slice(&ciphertext);
        Ok(blob)
    }

    pub fn decrypt_snapshot_blob(
        vault_key: &[u8; KEY_BYTES],
        blob: &[u8],
        user_id: &str,
    ) -> Result<Vec<u8>> {
        if blob.len() < SNAPSHOT_MAGIC.len() + NONCE_BYTES + TAG_BYTES || !blob.starts_with(SNAPSHOT_MAGIC) {
            return Err(KonError::InvalidEncryptedData("invalid FSK1 snapshot header or truncated payload".into()));
        }

        let nonce_start = SNAPSHOT_MAGIC.len();
        let nonce_end = nonce_start + NONCE_BYTES;
        let aad = format!("snapshot:v1:{user_id}");
        let cipher = Aes256Gcm::new_from_slice(vault_key).map_err(|_| KonError::Crypto)?;
        let compressed = cipher.decrypt(
            Nonce::from_slice(&blob[nonce_start..nonce_end]),
            Payload { msg: &blob[nonce_end..], aad: aad.as_bytes() },
        ).map_err(|_| KonError::Crypto)?;

        let compressed = Zeroizing::new(compressed);
        let decoder = zstd::stream::read::Decoder::new(compressed.as_slice())?;
        let mut limited = decoder.take((MAX_SNAPSHOT_PLAINTEXT + 1) as u64);
        let mut plaintext = Zeroizing::new(Vec::new());
        limited.read_to_end(&mut plaintext)?;
        if plaintext.len() > MAX_SNAPSHOT_PLAINTEXT {
            return Err(KonError::PayloadTooLarge { limit: MAX_SNAPSHOT_PLAINTEXT });
        }
        Ok(std::mem::take(&mut *plaintext))
    }

    pub fn encrypt_item(
        vault_key: &[u8; KEY_BYTES],
        user_id: &str,
        item_id: &str,
        plaintext_json: &[u8],
    ) -> Result<String> {
        encrypt_envelope(vault_key, plaintext_json, format!("item:{user_id}:{item_id}").as_bytes())
    }

    pub fn decrypt_item(
        vault_key: &[u8; KEY_BYTES],
        user_id: &str,
        item_id: &str,
        envelope: &str,
    ) -> Result<Vec<u8>> {
        decrypt_envelope(vault_key, envelope, format!("item:{user_id}:{item_id}").as_bytes())
    }
}

fn fresh_nonce() -> Result<[u8; NONCE_BYTES]> {
    let mut nonce = [0u8; NONCE_BYTES];
    getrandom::fill(&mut nonce).map_err(|_| KonError::Crypto)?;
    Ok(nonce)
}

fn encrypt_envelope(key: &[u8; KEY_BYTES], plaintext: &[u8], aad: &[u8]) -> Result<String> {
    let nonce = fresh_nonce()?;
    let cipher = Aes256Gcm::new_from_slice(key).map_err(|_| KonError::Crypto)?;
    let ciphertext = cipher.encrypt(
        Nonce::from_slice(&nonce),
        Payload { msg: plaintext, aad },
    ).map_err(|_| KonError::Crypto)?;
    Ok(format!("v1.{}.{}", STANDARD.encode(nonce), STANDARD.encode(ciphertext)))
}

fn decrypt_envelope(key: &[u8; KEY_BYTES], envelope: &str, aad: &[u8]) -> Result<Vec<u8>> {
    let mut parts = envelope.split('.');
    if parts.next() != Some("v1") {
        return Err(KonError::InvalidEncryptedData("unsupported encrypted envelope version".into()));
    }
    let nonce = STANDARD.decode(parts.next().unwrap_or_default())
        .map_err(|_| KonError::InvalidEncryptedData("invalid envelope nonce".into()))?;
    let ciphertext = STANDARD.decode(parts.next().unwrap_or_default())
        .map_err(|_| KonError::InvalidEncryptedData("invalid envelope ciphertext".into()))?;
    if parts.next().is_some() || nonce.len() != NONCE_BYTES || ciphertext.len() < TAG_BYTES {
        return Err(KonError::InvalidEncryptedData("malformed encrypted envelope".into()));
    }
    let cipher = Aes256Gcm::new_from_slice(key).map_err(|_| KonError::Crypto)?;
    cipher.decrypt(
        Nonce::from_slice(&nonce),
        Payload { msg: &ciphertext, aad },
    ).map_err(|_| KonError::Crypto)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn snapshot_matches_futon_header_and_roundtrips() {
        let key = [0x42; KEY_BYTES];
        let source = br#"{"schema_version":1,"history":[],"categories":[],"favourites":[]}"#;
        let encrypted = SyncCrypto::encrypt_snapshot_blob(&key, source, "futon-user").unwrap();
        assert_eq!(&encrypted[..4], b"FSK1");
        assert_eq!(SyncCrypto::decrypt_snapshot_blob(&key, &encrypted, "futon-user").unwrap(), source);
        assert!(SyncCrypto::decrypt_snapshot_blob(&key, &encrypted, "other-user").is_err());
    }

    #[test]
    fn item_envelopes_bind_user_and_record_identity() {
        let key = [0x24; KEY_BYTES];
        let payload = br#"{"type":"history","history":{"manga_id":7}}"#;
        let encrypted = SyncCrypto::encrypt_item(&key, "user-a", "history:7", payload).unwrap();
        assert_eq!(SyncCrypto::decrypt_item(&key, "user-a", "history:7", &encrypted).unwrap(), payload);
        assert!(SyncCrypto::decrypt_item(&key, "user-b", "history:7", &encrypted).is_err());
        assert!(SyncCrypto::decrypt_item(&key, "user-a", "history:8", &encrypted).is_err());
    }

    #[test]
    fn wrapped_key_supports_email_registration_and_user_id_login() {
        let wrapping_key = [0x31; KEY_BYTES];
        let vault_key = [0x72; KEY_BYTES];
        let envelope = SyncCrypto::wrap_vault_key(&wrapping_key, &vault_key, "reader@example.org").unwrap();
        assert_eq!(
            SyncCrypto::unwrap_vault_key(&wrapping_key, &envelope, "canonical-user-id", "Reader@Example.org").unwrap(),
            vault_key
        );
    }

    #[test]
    fn malformed_kdf_parameters_are_rejected() {
        assert!(SyncCrypto::derive_keys(b"password", "c2hvcnQ=", 1024, 1, 1).is_err());
        assert!(SyncCrypto::derive_keys(b"password", "c2hvcnQ=", 65_536, 3, 1).is_err());
    }

    #[test]
    fn email_normalization_is_stable() {
        assert_eq!(SyncCrypto::normalize_email(" Reader@Example.ORG "), "reader@example.org");
    }
}
