//! Linux Secret Service backed credentials.
//!
//! No file-based or plaintext fallback is provided. Every operation is moved off
//! the GTK/main thread because the Secret Service call may block on D-Bus or unlock UI.

use crate::{KonError, Result};
use keyring::Entry;
use std::sync::Arc;
use tokio::sync::Mutex;
use zeroize::Zeroizing;

const SERVICE: &str = "io.github.landwarderer.kon";

#[derive(Clone, Default)]
pub struct LinuxSecretStore {
    database_key_lock: Arc<Mutex<()>>,
}

impl LinuxSecretStore {
    pub fn new() -> Self {
        Self::default()
    }

    pub async fn set(&self, purpose: &str, identity: &str, secret: &[u8]) -> Result<()> {
        let username = validate_identifier(purpose, identity)?;
        let secret = Zeroizing::new(secret.to_vec());

        tokio::task::spawn_blocking(move || {
            let entry = Entry::new(SERVICE, &username)
                .map_err(|error| KonError::SecretStore(error.to_string()))?;
            entry.set_secret(&secret)
                .map_err(|error| KonError::SecretStore(error.to_string()))
        })
        .await
        .map_err(|error| KonError::Task(error.to_string()))?
    }

    pub async fn get(&self, purpose: &str, identity: &str) -> Result<Option<Zeroizing<Vec<u8>>>> {
        let username = validate_identifier(purpose, identity)?;
        let secret = tokio::task::spawn_blocking(move || {
            let entry = Entry::new(SERVICE, &username)
                .map_err(|error| KonError::SecretStore(error.to_string()))?;
            match entry.get_secret() {
                Ok(secret) => Ok(Some(secret)),
                Err(keyring::Error::NoEntry) => Ok(None),
                Err(error) => Err(KonError::SecretStore(error.to_string())),
            }
        })
        .await
        .map_err(|error| KonError::Task(error.to_string()))??;

        Ok(secret.map(Zeroizing::new))
    }

    pub async fn delete(&self, purpose: &str, identity: &str) -> Result<bool> {
        let username = validate_identifier(purpose, identity)?;
        tokio::task::spawn_blocking(move || {
            let entry = Entry::new(SERVICE, &username)
                .map_err(|error| KonError::SecretStore(error.to_string()))?;
            match entry.delete_credential() {
                Ok(()) => Ok(true),
                Err(keyring::Error::NoEntry) => Ok(false),
                Err(error) => Err(KonError::SecretStore(error.to_string())),
            }
        })
        .await
        .map_err(|error| KonError::Task(error.to_string()))?
    }

    /// Gets the device database key from Secret Service, creating it only when no
    /// entry exists. Failure to unlock or access Secret Service is a hard error.
    pub async fn get_or_create_database_key(
        &self,
        account_id: &str,
    ) -> Result<Zeroizing<[u8; 32]>> {
        let username = validate_identifier("database-key-v1", account_id)?;
        let _guard = self.database_key_lock.lock().await;

        tokio::task::spawn_blocking(move || {
            let entry = Entry::new(SERVICE, &username)
                .map_err(|error| KonError::SecretStore(error.to_string()))?;
            let mut key = Zeroizing::new([0_u8; 32]);

            match entry.get_secret() {
                Ok(secret) => {
                    let secret = Zeroizing::new(secret);
                    if secret.len() != key.len() {
                        return Err(KonError::SecretStore(
                            "stored database key has an invalid length; refusing to replace it"
                                .into(),
                        ));
                    }
                    key.copy_from_slice(&secret);
                }
                Err(keyring::Error::NoEntry) => {
                    getrandom::fill(&mut *key).map_err(|_| KonError::Crypto)?;
                    entry
                        .set_secret(&key[..])
                        .map_err(|error| KonError::SecretStore(error.to_string()))?;
                }
                Err(error) => return Err(KonError::SecretStore(error.to_string())),
            }

            Ok(key)
        })
        .await
        .map_err(|error| KonError::Task(error.to_string()))?
    }
}

fn validate_identifier(purpose: &str, identity: &str) -> Result<String> {
    let valid = |value: &str| {
        !value.is_empty()
            && value.len() <= 192
            && value
                .bytes()
                .all(|byte| byte.is_ascii_alphanumeric() || b"._:@-".contains(&byte))
    };
    if !valid(purpose) || !valid(identity) {
        return Err(KonError::InvalidConfiguration(
            "secret purpose and identity must use 1–192 ASCII letters, numbers, dots, underscores, colons, @, or hyphens"
                .into(),
        ));
    }

    Ok(format!("{purpose}:{identity}"))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn secret_identifiers_are_namespaced_and_reject_untrusted_characters() {
        assert_eq!(
            validate_identifier("sync-token", "user-123").unwrap(),
            "sync-token:user-123"
        );
        assert!(validate_identifier("sync-token", "../token").is_err());
        assert!(validate_identifier("sync token", "user-123").is_err());
        assert!(validate_identifier("", "user-123").is_err());
    }
}
