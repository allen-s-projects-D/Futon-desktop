//! Futon-compatible account lifecycle and protected desktop sessions.

use crate::secrets::LinuxSecretStore;
use crate::sync::api::{
    SyncApiClient, SyncLoginRequest, SyncRegisterRequest, SyncRotatePasswordRequest,
    SyncVaultDownload, SyncVaultMeta, SyncVaultUploadResponse,
};
use crate::sync::snapshot::VaultSnapshotDocument;
use crate::sync::crypto::{
    DEFAULT_KDF_ITERATIONS, DEFAULT_KDF_MEMORY_KIB, DEFAULT_KDF_PARALLELISM,
    DerivedKeys, SyncCrypto,
};
use crate::{KonError, Result};
use url::Url;
use zeroize::Zeroizing;

const ACTIVE_SESSION_PURPOSE: &str = "sync-active-user";
const ACTIVE_SESSION_ID: &str = "current";
const TOKEN_PURPOSE: &str = "sync-session-token";
const VAULT_KEY_PURPOSE: &str = "sync-vault-key";
const SERVER_URL_PURPOSE: &str = "sync-server-url";
const EMAIL_PURPOSE: &str = "sync-account-email";

/// An unlocked Futon phone-sync session. It intentionally does not implement Debug:
/// access tokens and vault keys must not appear in logs or diagnostics.
pub struct SyncSession {
    pub server_url: String,
    pub user_id: String,
    pub email: String,
    access_token: Zeroizing<String>,
    vault_key: Zeroizing<[u8; 32]>,
}

impl SyncSession {
    pub fn access_token(&self) -> &str {
        self.access_token.as_str()
    }

    pub fn vault_key(&self) -> &[u8; 32] {
        &self.vault_key
    }
}

pub enum SyncSnapshotDownload {
    NotModified,
    NotFound,
    Snapshot {
        version: i64,
        document: VaultSnapshotDocument,
    },
}

#[derive(Clone)]
pub struct SyncAccountService {
    api: SyncApiClient,
    secrets: LinuxSecretStore,
}

impl SyncAccountService {
    pub fn new(api: SyncApiClient, secrets: LinuxSecretStore) -> Self {
        Self { api, secrets }
    }

    pub async fn register(
        &self,
        server_url: &str,
        email: &str,
        password_utf8: Vec<u8>,
    ) -> Result<SyncSession> {
        let server_url = normalize_server_url(server_url)?;
        let email = normalize_email(email)?;
        let password = Zeroizing::new(password_utf8);
        let salt = SyncCrypto::generate_kdf_salt_base64()?;
        let derived = derive_keys_on_worker(
            password,
            salt.clone(),
            DEFAULT_KDF_MEMORY_KIB,
            DEFAULT_KDF_ITERATIONS,
            DEFAULT_KDF_PARALLELISM,
        )
        .await?;

        let vault_key = SyncCrypto::generate_vault_key()?;
        let wrapped_vault_key =
            SyncCrypto::wrap_vault_key(&derived.wrapping_key, &vault_key, &email)?;

        let response = self
            .api
            .register(
                &server_url,
                &SyncRegisterRequest {
                    email: email.clone(),
                    client_auth_key: derived.client_auth_key_base64.clone(),
                    kdf_salt: salt,
                    kdf_memory_kb: DEFAULT_KDF_MEMORY_KIB,
                    kdf_iterations: DEFAULT_KDF_ITERATIONS,
                    kdf_parallelism: DEFAULT_KDF_PARALLELISM,
                    wrapped_vault_key,
                },
            )
            .await?;

        let session = SyncSession {
            server_url,
            user_id: response.user_id,
            email: response.email,
            access_token: Zeroizing::new(response.token),
            vault_key,
        };
        self.persist_session(&session).await?;
        Ok(session)
    }

    pub async fn sign_in(
        &self,
        server_url: &str,
        email: &str,
        password_utf8: Vec<u8>,
    ) -> Result<SyncSession> {
        let server_url = normalize_server_url(server_url)?;
        let email = normalize_email(email)?;
        let password = Zeroizing::new(password_utf8);

        let auth = self.api.auth_params(&server_url, &email).await?;
        validate_kdf_parameters(
            &auth.kdf_salt,
            auth.kdf_memory_kb,
            auth.kdf_iterations,
            auth.kdf_parallelism,
        )?;
        let initial_keys = derive_keys_on_worker(
            Zeroizing::new(password.to_vec()),
            auth.kdf_salt.clone(),
            auth.kdf_memory_kb,
            auth.kdf_iterations,
            auth.kdf_parallelism,
        )
        .await?;

        let response = self
            .api
            .login(
                &server_url,
                &SyncLoginRequest {
                    email: email.clone(),
                    client_auth_key: initial_keys.client_auth_key_base64.clone(),
                },
            )
            .await?;

        validate_kdf_parameters(
            &response.kdf_salt,
            response.kdf_memory_kb,
            response.kdf_iterations,
            response.kdf_parallelism,
        )?;

        // Futon may return newer KDF parameters than were advertised immediately
        // before login (for example, if a password rotation raced this sign-in).
        validate_kdf_parameters(
            &response.kdf_salt,
            response.kdf_memory_kb,
            response.kdf_iterations,
            response.kdf_parallelism,
        )?;
        let login_keys = if response.kdf_salt == auth.kdf_salt
            && response.kdf_memory_kb == auth.kdf_memory_kb
            && response.kdf_iterations == auth.kdf_iterations
            && response.kdf_parallelism == auth.kdf_parallelism
        {
            None
        } else {
            Some(
                derive_keys_on_worker(
                    Zeroizing::new(password.to_vec()),
                    response.kdf_salt.clone(),
                    response.kdf_memory_kb,
                    response.kdf_iterations,
                    response.kdf_parallelism,
                )
                .await?,
            )
        };

        let selected_keys: &DerivedKeys = login_keys.as_ref().unwrap_or(&initial_keys);
        let vault_key = Zeroizing::new(SyncCrypto::unwrap_vault_key(
            &selected_keys.wrapping_key,
            &response.wrapped_vault_key,
            &response.user_id,
            &email,
        )?);

        let session = SyncSession {
            server_url,
            user_id: response.user_id,
            email,
            access_token: Zeroizing::new(response.token),
            vault_key,
        };
        self.persist_session(&session).await?;
        Ok(session)
    }

    pub async fn vault_meta(&self, session: &SyncSession) -> Result<SyncVaultMeta> {
        self.api
            .vault_meta(&session.server_url, session.access_token())
            .await
    }

    pub async fn download_vault_snapshot(
        &self,
        session: &SyncSession,
        known_version: Option<i64>,
    ) -> Result<SyncSnapshotDownload> {
        match self
            .api
            .download_vault(
                &session.server_url,
                session.access_token(),
                known_version,
            )
            .await?
        {
            SyncVaultDownload::NotModified => Ok(SyncSnapshotDownload::NotModified),
            SyncVaultDownload::NotFound => Ok(SyncSnapshotDownload::NotFound),
            SyncVaultDownload::Snapshot {
                version,
                encrypted_blob,
            } => {
                let plaintext = Zeroizing::new(SyncCrypto::decrypt_snapshot_blob(
                    session.vault_key(),
                    &encrypted_blob,
                    &session.user_id,
                )?);
                let document = VaultSnapshotDocument::parse(&plaintext)?;
                Ok(SyncSnapshotDownload::Snapshot { version, document })
            }
        }
    }

    /// Uploads a complete phone-compatible vault. Pass the last known version to
    /// enable optimistic concurrency; HTTP 412 is returned as a sync conflict error.
    pub async fn upload_vault_snapshot(
        &self,
        session: &SyncSession,
        document: &VaultSnapshotDocument,
        expected_version: Option<i64>,
    ) -> Result<SyncVaultUploadResponse> {
        let plaintext = Zeroizing::new(document.to_json()?);
        let encrypted = SyncCrypto::encrypt_snapshot_blob(
            session.vault_key(),
            &plaintext,
            &session.user_id,
        )?;
        self.api
            .upload_vault(
                &session.server_url,
                session.access_token(),
                encrypted,
                expected_version,
            )
            .await
    }

    /// Rotates the account password without re-encrypting the remote vault snapshot
    /// or granular records. The existing random vault key is simply re-wrapped.
    pub async fn rotate_password(
        &self,
        session: &mut SyncSession,
        old_password_utf8: Vec<u8>,
        new_password_utf8: Vec<u8>,
    ) -> Result<()> {
        let current = self
            .api
            .me(&session.server_url, session.access_token())
            .await?;
        let old_keys = derive_keys_on_worker(
            Zeroizing::new(old_password_utf8),
            current.kdf_salt.clone(),
            current.kdf_memory_kb,
            current.kdf_iterations,
            current.kdf_parallelism,
        )
        .await?;

        let new_salt = SyncCrypto::generate_kdf_salt_base64()?;
        let new_keys = derive_keys_on_worker(
            Zeroizing::new(new_password_utf8),
            new_salt.clone(),
            DEFAULT_KDF_MEMORY_KIB,
            DEFAULT_KDF_ITERATIONS,
            DEFAULT_KDF_PARALLELISM,
        )
        .await?;

        let unlocked_vault_key = Zeroizing::new(SyncCrypto::unwrap_vault_key(
            &old_keys.wrapping_key,
            &current.wrapped_vault_key,
            &session.user_id,
            &current.email,
        )?);
        let wrapped_vault_key =
            SyncCrypto::wrap_vault_key(&new_keys.wrapping_key, &unlocked_vault_key, &session.user_id)?;

        let response = self
            .api
            .rotate_password(
                &session.server_url,
                session.access_token(),
                &SyncRotatePasswordRequest {
                    old_client_auth_key: old_keys.client_auth_key_base64.clone(),
                    new_client_auth_key: new_keys.client_auth_key_base64.clone(),
                    new_kdf_salt: new_salt,
                    new_kdf_memory_kb: DEFAULT_KDF_MEMORY_KIB,
                    new_kdf_iterations: DEFAULT_KDF_ITERATIONS,
                    new_kdf_parallelism: DEFAULT_KDF_PARALLELISM,
                    new_wrapped_vault_key: wrapped_vault_key,
                },
            )
            .await?;

        if response.status.trim().is_empty() {
            return Err(KonError::InvalidConfiguration(
                "sync server returned an empty password-rotation status".into(),
            ));
        }

        session.vault_key = unlocked_vault_key;
        session.email = current.email;
        self.persist_session(session).await
    }

    /// Restores the last-used account. An incomplete or inaccessible keyring entry
    /// is an error rather than a reason to fall back to plaintext credentials.
    pub async fn load_session(&self) -> Result<Option<SyncSession>> {
        let Some(active_user) = self.secrets.get(ACTIVE_SESSION_PURPOSE, ACTIVE_SESSION_ID).await? else {
            return Ok(None);
        };
        let user_id = text_secret(active_user, "active sync account ID")?;

        let token = required_secret(&self.secrets, TOKEN_PURPOSE, &user_id).await?;
        let vault_key_bytes = self
            .secrets
            .get(VAULT_KEY_PURPOSE, &user_id)
            .await?
            .ok_or_else(|| KonError::SecretStore("the saved vault key is missing".into()))?;
        if vault_key_bytes.len() != 32 {
            return Err(KonError::SecretStore(
                "the saved vault key has an invalid length".into(),
            ));
        }
        let mut vault_key = Zeroizing::new([0_u8; 32]);
        vault_key.copy_from_slice(&vault_key_bytes);

        let server_url = required_secret(&self.secrets, SERVER_URL_PURPOSE, &user_id).await?;
        let email = required_secret(&self.secrets, EMAIL_PURPOSE, &user_id).await?;

        Ok(Some(SyncSession {
            server_url: normalize_server_url(&server_url)?,
            user_id,
            email: email.to_string(),
            access_token: token,
            vault_key,
        }))
    }

    pub async fn sign_out(&self) -> Result<bool> {
        let Some(active_user) = self.secrets.get(ACTIVE_SESSION_PURPOSE, ACTIVE_SESSION_ID).await? else {
            return Ok(false);
        };
        let user_id = text_secret(active_user, "active sync account ID")?;

        // Keep the active marker until all other values have been removed. If the
        // keyring is locked part-way through, the next launch reports the partial state.
        self.secrets.delete(TOKEN_PURPOSE, &user_id).await?;
        self.secrets.delete(VAULT_KEY_PURPOSE, &user_id).await?;
        self.secrets.delete(SERVER_URL_PURPOSE, &user_id).await?;
        self.secrets.delete(EMAIL_PURPOSE, &user_id).await?;
        self.secrets.delete(ACTIVE_SESSION_PURPOSE, ACTIVE_SESSION_ID).await?;
        Ok(true)
    }

    async fn persist_session(&self, session: &SyncSession) -> Result<()> {
        let entries: [(&str, &str, &[u8]); 5] = [
            (TOKEN_PURPOSE, &session.user_id, session.access_token.as_bytes()),
            (VAULT_KEY_PURPOSE, &session.user_id, &session.vault_key[..]),
            (SERVER_URL_PURPOSE, &session.user_id, session.server_url.as_bytes()),
            (EMAIL_PURPOSE, &session.user_id, session.email.as_bytes()),
            (ACTIVE_SESSION_PURPOSE, ACTIVE_SESSION_ID, session.user_id.as_bytes()),
        ];

        let mut saved: Vec<(&str, &str)> = Vec::with_capacity(entries.len());
        for (purpose, identity, secret) in entries {
            if let Err(error) = self.secrets.set(purpose, identity, secret).await {
                for (saved_purpose, saved_identity) in saved.into_iter().rev() {
                    let _ = self.secrets.delete(saved_purpose, saved_identity).await;
                }
                return Err(error);
            }
            saved.push((purpose, identity));
        }
        Ok(())
    }
}

async fn derive_keys_on_worker(
    password: Zeroizing<Vec<u8>>,
    salt: String,
    memory_kib: u32,
    iterations: u32,
    parallelism: u32,
) -> Result<DerivedKeys> {
    tokio::task::spawn_blocking(move || {
        SyncCrypto::derive_keys(&password, &salt, memory_kib, iterations, parallelism)
    })
    .await
    .map_err(|error| KonError::Task(error.to_string()))?
}

async fn required_secret(
    secrets: &LinuxSecretStore,
    purpose: &str,
    identity: &str,
) -> Result<Zeroizing<String>> {
    let bytes = secrets
        .get(purpose, identity)
        .await?
        .ok_or_else(|| KonError::SecretStore(format!("saved {purpose} entry is missing")))?;
    text_secret(bytes, purpose)
}

fn text_secret(bytes: Zeroizing<Vec<u8>>, label: &str) -> Result<Zeroizing<String>> {
    String::from_utf8(bytes.to_vec())
        .map(Zeroizing::new)
        .map_err(|_| KonError::SecretStore(format!("saved {label} is not valid UTF-8")))
}

fn normalize_email(raw: &str) -> Result<String> {
    let email = SyncCrypto::normalize_email(raw);
    let Some((local, domain)) = email.split_once('@') else {
        return Err(KonError::InvalidConfiguration("enter a valid sync account email".into()));
    };
    if local.is_empty() || domain.is_empty() || email.chars().any(char::is_whitespace) {
        return Err(KonError::InvalidConfiguration("enter a valid sync account email".into()));
    }
    Ok(email)
}

fn normalize_server_url(raw: &str) -> Result<String> {
    let url = Url::parse(raw.trim().trim_end_matches('/'))?;
    if url.scheme() != "https"
        || url.host_str().is_none()
        || !url.username().is_empty()
        || url.password().is_some()
        || url.query().is_some()
        || url.fragment().is_some()
    {
        return Err(KonError::InvalidUrl(
            "Futon phone sync requires an HTTPS URL without credentials, query, or fragment"
                .into(),
        ));
    }
    Ok(url.as_str().trim_end_matches('/').to_owned())
}

fn validate_kdf_parameters(salt: &str, memory_kib: u32, iterations: u32, parallelism: u32) -> Result<()> {
    // Derivation validates the salt and hard bounds before consuming the password.
    if !(65_536..=524_288).contains(&memory_kib)
        || !(3..=32).contains(&iterations)
        || !(1..=8).contains(&parallelism)
    {
        return Err(KonError::InvalidConfiguration(
            "sync server supplied unsupported password-derivation parameters".into(),
        ));
    }
    use base64::Engine as _;
    let decoded = base64::engine::general_purpose::STANDARD
        .decode(salt)
        .map_err(|_| KonError::InvalidEncryptedData("sync server supplied an invalid KDF salt".into()))?;
    if decoded.len() < 16 {
        return Err(KonError::InvalidEncryptedData(
            "sync server supplied a KDF salt shorter than 16 bytes".into(),
        ));
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn server_urls_require_https_and_reject_credentials() {
        assert_eq!(
            normalize_server_url("https://sync.example.test/futon/").unwrap(),
            "https://sync.example.test/futon"
        );
        assert!(normalize_server_url("http://sync.example.test").is_err());
        assert!(normalize_server_url("https://user:pass@sync.example.test").is_err());
        assert!(normalize_server_url("https://sync.example.test?token=x").is_err());
    }

    #[test]
    fn account_email_is_trimmed_and_case_folded() {
        assert_eq!(normalize_email(" Reader@Example.Test ").unwrap(), "reader@example.test");
        assert!(normalize_email("no-at-sign").is_err());
    }
}
