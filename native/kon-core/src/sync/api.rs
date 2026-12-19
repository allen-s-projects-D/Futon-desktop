//! HTTP client for the Futon Android sync-server wire contract.

use crate::network::NetworkClient;
use crate::{KonError, Result};
use reqwest::{Method, StatusCode, header};
use serde::{Deserialize, Serialize, de::DeserializeOwned};
use url::Url;

const MAX_JSON_BYTES: usize = 16 * 1024 * 1024;
pub const MAX_VAULT_BYTES: usize = 25 * 1024 * 1024;
pub const MAX_ITEMS_REQUEST_BYTES: usize = 2 * 1024 * 1024;

#[derive(Clone)]
pub struct SyncApiClient {
    client: reqwest::Client,
}

#[derive(Clone, Debug, Deserialize)]
pub struct SyncAuthParams {
    pub kdf_salt: String,
    pub kdf_memory_kb: u32,
    pub kdf_iterations: u32,
    pub kdf_parallelism: u32,
}

#[derive(Clone, Debug, Serialize)]
pub struct SyncRegisterRequest {
    pub email: String,
    pub client_auth_key: String,
    pub kdf_salt: String,
    pub kdf_memory_kb: u32,
    pub kdf_iterations: u32,
    pub kdf_parallelism: u32,
    pub wrapped_vault_key: String,
}

#[derive(Clone, Debug, Deserialize)]
pub struct SyncRegisterResponse {
    pub token: String,
    pub user_id: String,
    pub email: String,
}

#[derive(Clone, Debug, Serialize)]
pub struct SyncLoginRequest {
    pub email: String,
    pub client_auth_key: String,
}

#[derive(Clone, Debug, Deserialize)]
pub struct SyncLoginResponse {
    pub token: String,
    pub user_id: String,
    pub wrapped_vault_key: String,
    pub kdf_salt: String,
    pub kdf_memory_kb: u32,
    pub kdf_iterations: u32,
    pub kdf_parallelism: u32,
}

#[derive(Clone, Debug, Deserialize)]
pub struct SyncUserResponse {
    pub user_id: String,
    pub email: String,
    pub wrapped_vault_key: String,
    pub kdf_salt: String,
    pub kdf_memory_kb: u32,
    pub kdf_iterations: u32,
    pub kdf_parallelism: u32,
    pub created_at: i64,
    pub updated_at: i64,
}

#[derive(Clone, Debug, Serialize)]
pub struct SyncRotatePasswordRequest {
    pub old_client_auth_key: String,
    pub new_client_auth_key: String,
    pub new_kdf_salt: String,
    pub new_kdf_memory_kb: u32,
    pub new_kdf_iterations: u32,
    pub new_kdf_parallelism: u32,
    pub new_wrapped_vault_key: String,
}

#[derive(Clone, Debug, Deserialize)]
pub struct SyncRotatePasswordResponse {
    pub status: String,
}

#[derive(Clone, Debug, Deserialize)]
pub struct SyncVaultMeta {
    pub exists: bool,
    pub version: Option<i64>,
    pub updated_at: Option<i64>,
    #[serde(default)]
    pub size_bytes: u64,
}

#[derive(Clone, Debug, Deserialize)]
pub struct SyncVaultUploadResponse {
    pub version: i64,
    pub updated_at: i64,
    pub size_bytes: u64,
}

#[derive(Clone, Debug, Deserialize)]
pub struct SyncVaultItem {
    pub id: String,
    pub user_id: Option<String>,
    pub encrypted_payload: String,
    pub version: i64,
    pub deleted_at: Option<i64>,
    pub created_at: i64,
    pub updated_at: i64,
}

#[derive(Clone, Debug, Deserialize)]
pub struct SyncItemsPage {
    pub items: Vec<SyncVaultItem>,
    pub server_timestamp: i64,
    pub next_cursor: Option<String>,
    #[serde(default)]
    pub has_more: bool,
}

#[derive(Clone, Debug, Serialize)]
pub struct SyncVaultItemUpsert {
    pub id: String,
    pub encrypted_payload: String,
    pub deleted_at: Option<i64>,
}

#[derive(Clone, Debug, Serialize)]
pub struct SyncPostItemsRequest {
    pub items: Vec<SyncVaultItemUpsert>,
}

#[derive(Clone, Debug, Deserialize)]
pub struct SyncPostItemsResponse {
    pub synced: Vec<SyncItemSyncResult>,
    pub server_timestamp: i64,
}

#[derive(Clone, Debug, Deserialize)]
pub struct SyncItemSyncResult {
    pub id: String,
    pub version: i64,
    pub updated_at: i64,
}

#[derive(Clone, Debug)]
pub enum SyncVaultDownload {
    NotModified,
    NotFound,
    Snapshot { version: i64, encrypted_blob: Vec<u8> },
}

#[derive(Deserialize)]
struct ServerError {
    error: String,
}

impl SyncApiClient {
    pub fn new(network: &NetworkClient) -> Self {
        Self { client: network.client() }
    }

    pub async fn health(&self, base_url: &str) -> Result<serde_json::Value> {
        self.get_json(base_url, &["api", "health"], None).await
    }

    pub async fn auth_params(&self, base_url: &str, email: &str) -> Result<SyncAuthParams> {
        let url = endpoint(base_url, &["api", "auth", "params"])?;
        let response = self.client.get(url).query(&[("email", email)]).send().await?;
        decode_json(response, MAX_JSON_BYTES).await
    }

    pub async fn register(&self, base_url: &str, request: &SyncRegisterRequest) -> Result<SyncRegisterResponse> {
        self.post_json(base_url, &["api", "auth", "register"], request).await
    }

    pub async fn login(&self, base_url: &str, request: &SyncLoginRequest) -> Result<SyncLoginResponse> {
        self.post_json(base_url, &["api", "auth", "login"], request).await
    }

    pub async fn me(&self, base_url: &str, token: &str) -> Result<SyncUserResponse> {
        let url = endpoint(base_url, &["api", "auth", "me"])?;
        decode_json(self.client.get(url).bearer_auth(token).send().await?, MAX_JSON_BYTES).await
    }

    pub async fn rotate_password(
        &self,
        base_url: &str,
        token: &str,
        request: &SyncRotatePasswordRequest,
    ) -> Result<SyncRotatePasswordResponse> {
        let url = endpoint(base_url, &["api", "auth", "rotate-password"])?;
        let response = self.client.post(url).bearer_auth(token).json(request).send().await?;
        decode_json(response, MAX_JSON_BYTES).await
    }

    pub async fn vault_meta(&self, base_url: &str, token: &str) -> Result<SyncVaultMeta> {
        let url = endpoint(base_url, &["api", "vault", "sync", "meta"])?;
        decode_json(self.client.get(url).bearer_auth(token).send().await?, MAX_JSON_BYTES).await
    }

    pub async fn download_vault(
        &self,
        base_url: &str,
        token: &str,
        known_version: Option<i64>,
    ) -> Result<SyncVaultDownload> {
        let url = endpoint(base_url, &["api", "vault", "sync"])?;
        let mut request = self.client.get(url).bearer_auth(token);
        if let Some(version) = known_version.filter(|version| *version > 0) {
            request = request.header(header::IF_NONE_MATCH, format!("\"{version}\""));
        }
        let response = request.send().await?;
        match response.status() {
            StatusCode::NOT_MODIFIED => Ok(SyncVaultDownload::NotModified),
            StatusCode::NOT_FOUND => Ok(SyncVaultDownload::NotFound),
            status if status.is_success() => {
                let version = response.headers().get(header::ETAG)
                    .and_then(|value| value.to_str().ok())
                    .and_then(parse_etag)
                    .ok_or_else(|| KonError::InvalidConfiguration("sync server did not return a valid vault version".into()))?;
                let body = read_bounded(response, MAX_VAULT_BYTES).await?;
                Ok(SyncVaultDownload::Snapshot { version, encrypted_blob: body })
            }
            _ => Err(parse_server_error(response).await),
        }
    }

    pub async fn upload_vault(
        &self,
        base_url: &str,
        token: &str,
        encrypted_blob: Vec<u8>,
        expected_version: Option<i64>,
    ) -> Result<SyncVaultUploadResponse> {
        if encrypted_blob.len() > MAX_VAULT_BYTES {
            return Err(KonError::PayloadTooLarge { limit: MAX_VAULT_BYTES });
        }
        let url = endpoint(base_url, &["api", "vault", "sync"])?;
        let mut request = self.client.request(Method::POST, url)
            .bearer_auth(token)
            .header(header::CONTENT_TYPE, "application/octet-stream")
            .body(encrypted_blob);
        if let Some(version) = expected_version.filter(|version| *version > 0) {
            request = request.header(header::IF_MATCH, format!("\"{version}\""));
        }
        decode_json(request.send().await?, MAX_JSON_BYTES).await
    }

    pub async fn get_items(
        &self,
        base_url: &str,
        token: &str,
        since_ms: Option<i64>,
        limit: Option<u32>,
        cursor: Option<&str>,
    ) -> Result<SyncItemsPage> {
        let url = endpoint(base_url, &["api", "items"])?;
        let mut query = Vec::new();
        if let Some(since) = since_ms.filter(|value| *value > 0) {
            query.push(("since", since.to_string()));
        }
        if let Some(limit) = limit.filter(|value| *value > 0) {
            query.push(("limit", limit.to_string()));
        }
        if let Some(cursor) = cursor.filter(|value| !value.is_empty()) {
            query.push(("cursor", cursor.to_string()));
        }
        let response = self.client.get(url).bearer_auth(token).query(&query).send().await?;
        decode_json(response, MAX_JSON_BYTES).await
    }

    pub async fn post_items(
        &self,
        base_url: &str,
        token: &str,
        payload: &SyncPostItemsRequest,
    ) -> Result<SyncPostItemsResponse> {
        let bytes = serde_json::to_vec(payload)?;
        if bytes.len() > MAX_ITEMS_REQUEST_BYTES {
            return Err(KonError::PayloadTooLarge { limit: MAX_ITEMS_REQUEST_BYTES });
        }
        let url = endpoint(base_url, &["api", "items"])?;
        let response = self.client.post(url).bearer_auth(token).json(payload).send().await?;
        decode_json(response, MAX_JSON_BYTES).await
    }

    async fn get_json<T: DeserializeOwned>(&self, base_url: &str, segments: &[&str], token: Option<&str>) -> Result<T> {
        let url = endpoint(base_url, segments)?;
        let mut request = self.client.get(url);
        if let Some(token) = token {
            request = request.bearer_auth(token);
        }
        decode_json(request.send().await?, MAX_JSON_BYTES).await
    }

    async fn post_json<T: Serialize, R: DeserializeOwned>(
        &self,
        base_url: &str,
        segments: &[&str],
        body: &T,
    ) -> Result<R> {
        let bytes = serde_json::to_vec(body)?;
        if bytes.len() > MAX_JSON_BYTES {
            return Err(KonError::PayloadTooLarge { limit: MAX_JSON_BYTES });
        }
        let url = endpoint(base_url, segments)?;
        decode_json(self.client.post(url).json(body).send().await?, MAX_JSON_BYTES).await
    }
}

fn endpoint(base_url: &str, segments: &[&str]) -> Result<Url> {
    let mut base = Url::parse(base_url.trim_end_matches('/'))?;
    if base.scheme() != "https"
        || base.host_str().is_none()
        || !base.username().is_empty()
        || base.password().is_some()
        || base.query().is_some()
        || base.fragment().is_some()
    {
        return Err(KonError::InvalidUrl(
            "Futon account sync requires HTTPS and rejects embedded credentials, query, or fragment".into(),
        ));
    }
    {
        let mut path = base.path_segments_mut()
            .map_err(|_| KonError::InvalidUrl("sync URL cannot be a base URL".into()))?;
        path.pop_if_empty();
        for segment in segments {
            path.push(segment);
        }
    }
    Ok(base)
}

async fn decode_json<T: DeserializeOwned>(response: reqwest::Response, limit: usize) -> Result<T> {
    let bytes = read_success_body(response, limit).await?;
    Ok(serde_json::from_slice(&bytes)?)
}

async fn read_success_body(response: reqwest::Response, limit: usize) -> Result<Vec<u8>> {
    if !response.status().is_success() {
        return Err(parse_server_error(response).await);
    }
    read_bounded(response, limit).await
}

async fn read_bounded(mut response: reqwest::Response, limit: usize) -> Result<Vec<u8>> {
    if response.content_length().is_some_and(|length| length > limit as u64) {
        return Err(KonError::PayloadTooLarge { limit });
    }
    let mut body = Vec::new();
    while let Some(chunk) = response.chunk().await? {
        if body.len().saturating_add(chunk.len()) > limit {
            return Err(KonError::PayloadTooLarge { limit });
        }
        body.extend_from_slice(&chunk);
    }
    Ok(body)
}

async fn parse_server_error(response: reqwest::Response) -> KonError {
    let status = response.status().as_u16();
    let body = read_bounded(response, 64 * 1024).await.unwrap_or_default();
    let message = serde_json::from_slice::<ServerError>(&body)
        .map(|server_error| server_error.error)
        .unwrap_or_else(|_| String::from_utf8_lossy(&body).chars().take(2_048).collect());
    KonError::SyncServer {
        status,
        message: if message.trim().is_empty() { "request failed".into() } else { message },
    }
}

fn parse_etag(value: &str) -> Option<i64> {
    value.trim().trim_start_matches("W/").trim_matches('"').parse().ok()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn endpoint_preserves_configured_server_path_prefix() {
        let url = endpoint("https://sync.example.org/futon/", &["api", "auth", "me"]).unwrap();
        assert_eq!(url.as_str(), "https://sync.example.org/futon/api/auth/me");
    }

    #[test]
    fn sync_server_requires_https_and_rejects_embedded_credentials() {
        assert!(endpoint("http://sync.example.org", &["api", "health"]).is_err());
        assert!(endpoint("https://alice:secret@sync.example.org", &["api", "health"]).is_err());
        assert!(endpoint("https://sync.example.org", &["api", "health"]).is_ok());
    }

    #[test]
    fn etag_parser_accepts_weak_and_quoted_versions() {
        assert_eq!(parse_etag("\"12\""), Some(12));
        assert_eq!(parse_etag("W/\"13\""), Some(13));
        assert_eq!(parse_etag("invalid"), None);
    }
}
