//! Secure HTTP transport for parser/source adapters.
//!
//! Credentials are retrieved from Secret Service, request concurrency is bounded,
//! redirects are validated manually, and response bodies have hard size limits.

use crate::library::SourceId;
use crate::network::{NetworkClient, NetworkRouter};
use crate::secrets::LinuxSecretStore;
use crate::source::{SourceDescriptor, SourceError};
use crate::{KonError, Result};
use reqwest::header::{
    HeaderMap, HeaderName, HeaderValue, CONTENT_LENGTH, CONTENT_TYPE, LOCATION,
};
use reqwest::{Method, StatusCode};
use serde::{Deserialize, Serialize};
use std::collections::{BTreeMap, BTreeSet, HashMap};
use std::str::FromStr;
use std::sync::Arc;
use std::time::{Duration, Instant};
use tokio::sync::{Mutex, Semaphore};
use url::Url;
use zeroize::Zeroizing;

const SESSION_PURPOSE: &str = "source-http-session-v1";
const MAX_HEADER_COUNT: usize = 64;
const MAX_HEADER_NAME_BYTES: usize = 128;
const MAX_HEADER_VALUE_BYTES: usize = 8 * 1024;
const MAX_SESSION_BYTES: usize = 256 * 1024;
const MAX_REDIRECTS: usize = 8;
const DEFAULT_RESPONSE_LIMIT: usize = 24 * 1024 * 1024;

#[derive(Clone, Debug, Default, Serialize, Deserialize)]
pub struct SourceCredentials {
    /// Non-sensitive headers reused across the source's explicitly approved hosts.
    /// Cookie and Authorization values here are applied only to the source base host.
    pub headers: BTreeMap<String, String>,
    /// Sensitive headers scoped to an exact host, such as a login cookie for the
    /// source host or a separate API token for its API subdomain.
    #[serde(default)]
    pub host_headers: BTreeMap<String, BTreeMap<String, String>>,
}

#[derive(Clone)]
pub struct SourceCredentialStore {
    secrets: LinuxSecretStore,
}

impl SourceCredentialStore {
    pub fn new(secrets: LinuxSecretStore) -> Self {
        Self { secrets }
    }

    pub async fn save(&self, source_id: &SourceId, credentials: &SourceCredentials) -> Result<()> {
        validate_credentials(credentials)?;
        let encoded = Zeroizing::new(serde_json::to_vec(credentials)?);
        if encoded.len() > MAX_SESSION_BYTES {
            return Err(KonError::PayloadTooLarge { limit: MAX_SESSION_BYTES });
        }
        self.secrets
            .set(SESSION_PURPOSE, &source_id.0, &encoded)
            .await
    }

    pub async fn load(&self, source_id: &SourceId) -> Result<SourceCredentials> {
        let Some(encoded) = self.secrets.get(SESSION_PURPOSE, &source_id.0).await? else {
            return Ok(SourceCredentials::default());
        };
        if encoded.len() > MAX_SESSION_BYTES {
            return Err(KonError::SecretStore(
                "stored source session exceeds the permitted size".into(),
            ));
        }
        let credentials: SourceCredentials = serde_json::from_slice(&encoded)
            .map_err(|error| KonError::SecretStore(format!("stored source session is invalid: {error}")))?;
        validate_credentials(&credentials)?;
        Ok(credentials)
    }

    pub async fn clear(&self, source_id: &SourceId) -> Result<bool> {
        self.secrets.delete(SESSION_PURPOSE, &source_id.0).await
    }
}

#[derive(Clone, Debug)]
pub struct SourceRequestPolicy {
    /// Exact hosts or parent domains explicitly trusted for this parser.
    /// Add known image/CDN hosts here; do not accept arbitrary redirect hosts.
    pub allowed_hosts: BTreeSet<String>,
    pub allow_insecure_http: bool,
    pub max_response_bytes: usize,
    pub max_redirects: usize,
    pub minimum_interval: Duration,
}

impl SourceRequestPolicy {
    pub fn for_source(descriptor: &SourceDescriptor) -> Result<Self> {
        let mut allowed_hosts = BTreeSet::new();
        if let Some(base_url) = &descriptor.base_url {
            let url = Url::parse(base_url)
                .map_err(|error| KonError::InvalidUrl(error.to_string()))?;
            let host = url.host_str().ok_or_else(|| {
                KonError::InvalidUrl("source base URL has no host".into())
            })?;
            allowed_hosts.insert(host.to_ascii_lowercase());
        }
        Ok(Self {
            allowed_hosts,
            allow_insecure_http: false,
            max_response_bytes: DEFAULT_RESPONSE_LIMIT,
            max_redirects: MAX_REDIRECTS,
            minimum_interval: Duration::from_millis(500),
        })
    }

    fn validate(&self, destination: &str) -> Result<Url> {
        let url = NetworkClient::validate_destination(destination)?;
        if !self.allow_insecure_http && url.scheme() != "https" {
            return Err(KonError::InvalidUrl(
                "source requests require HTTPS unless insecure HTTP is explicitly enabled".into(),
            ));
        }
        let host = url.host_str().unwrap_or_default();
        if !host_is_allowed(host, &self.allowed_hosts) {
            return Err(KonError::InvalidUrl(
                "destination host is not in this source's approved host list".into(),
            ));
        }
        if self.max_response_bytes == 0 || self.max_response_bytes > 64 * 1024 * 1024 {
            return Err(KonError::InvalidConfiguration(
                "source response limit must be between 1 byte and 64 MiB".into(),
            ));
        }
        Ok(url)
    }
}

#[derive(Clone, Debug)]
pub struct SourceHttpResponse {
    pub final_url: Url,
    pub status: StatusCode,
    pub content_type: Option<String>,
    pub body: Vec<u8>,
}

#[derive(Clone)]
pub struct SourceHttpTransport {
    router: NetworkRouter,
    credentials: SourceCredentialStore,
    global_limit: Arc<Semaphore>,
    per_source_limits: Arc<Mutex<HashMap<SourceId, Arc<Semaphore>>>>,
    last_request: Arc<Mutex<HashMap<SourceId, Instant>>>,
    per_source_concurrency: usize,
}

impl SourceHttpTransport {
    pub fn new(
        router: NetworkRouter,
        credentials: SourceCredentialStore,
        global_concurrency: usize,
        per_source_concurrency: usize,
    ) -> Self {
        Self {
            router,
            credentials,
            global_limit: Arc::new(Semaphore::new(global_concurrency.clamp(1, 128))),
            per_source_limits: Arc::new(Mutex::new(HashMap::new())),
            last_request: Arc::new(Mutex::new(HashMap::new())),
            per_source_concurrency: per_source_concurrency.clamp(1, 16),
        }
    }

    pub async fn get(
        &self,
        descriptor: &SourceDescriptor,
        destination: &str,
        policy: &SourceRequestPolicy,
    ) -> std::result::Result<SourceHttpResponse, SourceError> {
        let mut current = policy
            .validate(destination)
            .map_err(|error| SourceError::Request(error.to_string()))?;
        let source_id = descriptor.id.clone();

        let source_permit = self.source_semaphore(&source_id).await
            .acquire_owned().await
            .map_err(|error| SourceError::Request(error.to_string()))?;
        let global_permit = self.global_limit.clone().acquire_owned().await
            .map_err(|error| SourceError::Request(error.to_string()))?;

        self.enforce_minimum_interval(&source_id, policy.minimum_interval).await;

        let client = self.router.client_for_source(&source_id)
            .map_err(|error| SourceError::Request(error.to_string()))?;
        let mut credentials = self.credentials.load(&source_id).await
            .map_err(|error| SourceError::Request(error.to_string()))?;
        let base_host = descriptor
            .base_url
            .as_deref()
            .and_then(|value| Url::parse(value).ok())
            .and_then(|url| url.host_str().map(str::to_ascii_lowercase));
        let mut headers = credentials_to_headers(
            &credentials,
            current.host_str().unwrap_or_default(),
            base_host.as_deref(),
        )
        .map_err(|error| SourceError::Request(error.to_string()))?;
        let mut may_send_credentials = true;

        let redirects = policy.max_redirects.min(MAX_REDIRECTS);
        for redirect_count in 0..=redirects {
            let response = client
                .request(Method::GET, current.clone())
                .headers(if may_send_credentials { headers.clone() } else { HeaderMap::new() })
                .send()
                .await
                .map_err(sanitize_network_error)?;

            if is_redirect(response.status()) {
                if redirect_count >= redirects {
                    return Err(SourceError::Request(
                        "source exceeded the configured redirect limit".into(),
                    ));
                }
                let location = response.headers().get(LOCATION)
                    .and_then(|value| value.to_str().ok())
                    .ok_or_else(|| SourceError::InvalidData(
                        "source returned a redirect without a valid Location header".into(),
                    ))?;
                let next = current.join(location)
                    .map_err(|error| SourceError::InvalidData(error.to_string()))?;
                let validated = policy.validate(next.as_str())
                    .map_err(|error| SourceError::Request(error.to_string()))?;

                if current.scheme() == "https" && validated.scheme() != "https" {
                    return Err(SourceError::Request(
                        "source redirect attempted an HTTPS downgrade".into(),
                    ));
                }

                if !same_origin(&current, &validated) {
                    may_send_credentials = false;
                    headers = HeaderMap::new();
                }
                current = validated;
                continue;
            }

            if !response.status().is_success() {
                let status = response.status();
                return Err(SourceError::Request(format!("source returned HTTP {status}")));
            }

            let content_type = response.headers()
                .get(CONTENT_TYPE)
                .and_then(|value| value.to_str().ok())
                .map(str::to_owned);
            let set_cookies = response.headers()
                .get_all(SET_COOKIE)
                .iter()
                .filter_map(|value| value.to_str().ok().map(str::to_owned))
                .collect::<Vec<_>>();
            let content_length = response.headers()
                .get(CONTENT_LENGTH)
                .and_then(|value| value.to_str().ok())
                .and_then(|value| value.parse::<usize>().ok());
            if content_length.is_some_and(|length| length > policy.max_response_bytes) {
                return Err(SourceError::InvalidData(
                    "source response exceeded the configured byte limit".into(),
                ));
            }

            let mut response = response;
            let mut body = Vec::with_capacity(content_length.unwrap_or(0).min(policy.max_response_bytes));
            while let Some(chunk) = response.chunk().await
                .map_err(sanitize_network_error)?
            {
                if body.len().saturating_add(chunk.len()) > policy.max_response_bytes {
                    return Err(SourceError::InvalidData(
                        "source response exceeded the configured byte limit".into(),
                    ));
                }
                body.extend_from_slice(&chunk);
            }

            if !set_cookies.is_empty() {
                let host = current.host_str().unwrap_or_default().to_ascii_lowercase();
                let scoped_headers = credentials.host_headers.entry(host).or_default();
                let existing_cookie = scoped_headers
                    .iter()
                    .find(|(name, _)| name.eq_ignore_ascii_case("cookie"))
                    .map(|(_, value)| value.as_str());
                match merge_set_cookies(existing_cookie, &set_cookies) {
                    Some(cookie_header) => {
                        scoped_headers.retain(|name, _| !name.eq_ignore_ascii_case("cookie"));
                        scoped_headers.insert("Cookie".into(), cookie_header);
                    }
                    None => {
                        scoped_headers.retain(|name, _| !name.eq_ignore_ascii_case("cookie"));
                    }
                }
                self.credentials.save(&source_id, &credentials).await
                    .map_err(|error| SourceError::Request(format!(
                        "unable to securely persist source session cookies: {error}"
                    )))?;
            }

            drop(global_permit);
            drop(source_permit);
            return Ok(SourceHttpResponse {
                final_url: current,
                status: response.status(),
                content_type,
                body,
            });
        }

        Err(SourceError::Request("source redirect loop exceeded its limit".into()))
    }

    async fn source_semaphore(&self, source_id: &SourceId) -> Arc<Semaphore> {
        let mut limits = self.per_source_limits.lock().await;
        limits
            .entry(source_id.clone())
            .or_insert_with(|| Arc::new(Semaphore::new(self.per_source_concurrency)))
            .clone()
    }

    async fn enforce_minimum_interval(&self, source_id: &SourceId, interval: Duration) {
        if interval.is_zero() {
            return;
        }
        let mut last_requests = self.last_request.lock().await;
        if let Some(last) = last_requests.get(source_id) {
            let elapsed = last.elapsed();
            if elapsed < interval {
                tokio::time::sleep(interval - elapsed).await;
            }
        }
        last_requests.insert(source_id.clone(), Instant::now());
    }
}

fn sanitize_network_error(error: reqwest::Error) -> SourceError {
    // reqwest errors may include the full request URL. Source URLs can contain
    // access tokens or other sensitive query parameters, so remove the URL.
    SourceError::Request(error.without_url().to_string())
}

fn merge_set_cookies(existing: Option<&str>, set_cookies: &[String]) -> Option<String> {
    let mut cookies = BTreeMap::<String, String>::new();

    if let Some(existing) = existing {
        for item in existing.split(';') {
            if let Some((name, value)) = item.trim().split_once('=') {
                let name = name.trim();
                if !name.is_empty() {
                    cookies.insert(name.to_owned(), value.trim().to_owned());
                }
            }
        }
    }

    for set_cookie in set_cookies {
        let Some(pair) = set_cookie.split(';').next() else {
            continue;
        };
        let Some((name, value)) = pair.trim().split_once('=') else {
            continue;
        };
        let name = name.trim();
        if name.is_empty() || HeaderName::from_bytes(name.as_bytes()).is_err() {
            continue;
        }

        let deletes_cookie = set_cookie.split(';').skip(1).any(|attribute| {
            let Some((key, value)) = attribute.trim().split_once('=') else {
                return false;
            };
            key.trim().eq_ignore_ascii_case("max-age") && value.trim() == "0"
        });

        if deletes_cookie {
            cookies.remove(name);
        } else {
            cookies.insert(name.to_owned(), value.trim().to_owned());
        }
    }

    if cookies.is_empty() {
        None
    } else {
        Some(
            cookies
                .into_iter()
                .map(|(name, value)| format!("{name}={value}"))
                .collect::<Vec<_>>()
                .join("; "),
        )
    }
}

fn validate_credentials(credentials: &SourceCredentials) -> Result<()> {
    let total_headers = credentials.headers.len()
        + credentials.host_headers.values().map(BTreeMap::len).sum::<usize>();
    if total_headers > MAX_HEADER_COUNT
        || credentials.host_headers.len() > MAX_HEADER_COUNT
    {
        return Err(KonError::InvalidConfiguration(
            "source session contains too many custom headers or host scopes".into(),
        ));
    }

    for (host, headers) in &credentials.host_headers {
        let parsed = Url::parse(&format!("https://{host}"))
            .map_err(|_| KonError::InvalidConfiguration("source credential host scope is invalid".into()))?;
        if parsed.host_str().is_none()
            || parsed.host_str().is_some_and(|parsed_host| !parsed_host.eq_ignore_ascii_case(host))
            || parsed.port().is_some()
            || parsed.path() != "/"
            || parsed.query().is_some()
            || parsed.fragment().is_some()
        {
            return Err(KonError::InvalidConfiguration(
                "source credential scopes must be host names only".into(),
            ));
        }
        validate_header_map(headers)?;
    }
    validate_header_map(&credentials.headers)
}

fn validate_header_map(headers: &BTreeMap<String, String>) -> Result<()> {
    for (name, value) in headers {
        if name.is_empty()
            || name.len() > MAX_HEADER_NAME_BYTES
            || value.len() > MAX_HEADER_VALUE_BYTES
        {
            return Err(KonError::InvalidConfiguration(
                "source session header name or value exceeds its limit".into(),
            ));
        }
        let header_name = HeaderName::from_bytes(name.as_bytes())
            .map_err(|error| KonError::InvalidConfiguration(format!("invalid source header name: {error}")))?;
        let _header_value = HeaderValue::from_str(value)
            .map_err(|error| KonError::InvalidConfiguration(format!("invalid source header value: {error}")))?;
        if matches!(
            header_name.as_str(),
            "host" | "content-length" | "connection" | "transfer-encoding" | "proxy-authorization"
        ) {
            return Err(KonError::InvalidConfiguration(
                "source session cannot override a hop-by-hop or routing header".into(),
            ));
        }
    }
    Ok(())
}

fn credentials_to_headers(
    credentials: &SourceCredentials,
    request_host: &str,
    source_base_host: Option<&str>,
) -> Result<HeaderMap> {
    let mut headers = HeaderMap::new();
    for (name, value) in &credentials.headers {
        let header_name = HeaderName::from_bytes(name.as_bytes())
            .map_err(|error| KonError::InvalidConfiguration(error.to_string()))?;
        let sensitive = matches!(header_name.as_str(), "cookie" | "authorization");
        if !sensitive
            || source_base_host.is_some_and(|host| host.eq_ignore_ascii_case(request_host))
        {
            let header_value = HeaderValue::from_str(value)
                .map_err(|error| KonError::InvalidConfiguration(error.to_string()))?;
            headers.insert(header_name, header_value);
        }
    }

    for (scope, scoped_headers) in &credentials.host_headers {
        if request_host.eq_ignore_ascii_case(scope) {
            for (name, value) in scoped_headers {
                let header_name = HeaderName::from_bytes(name.as_bytes())
                    .map_err(|error| KonError::InvalidConfiguration(error.to_string()))?;
                let header_value = HeaderValue::from_str(value)
                    .map_err(|error| KonError::InvalidConfiguration(error.to_string()))?;
                headers.insert(header_name, header_value);
            }
        }
    }
    Ok(headers)
}

fn host_is_allowed(host: &str, allowed_hosts: &BTreeSet<String>) -> bool {
    let host = host.trim_end_matches('.').to_ascii_lowercase();
    allowed_hosts.iter().any(|allowed| {
        let allowed = allowed.trim_start_matches('.').trim_end_matches('.').to_ascii_lowercase();
        host == allowed || host.ends_with(&format!(".{allowed}"))
    })
}

fn same_origin(left: &Url, right: &Url) -> bool {
    left.scheme() == right.scheme()
        && left.host_str().map(str::to_ascii_lowercase)
            == right.host_str().map(str::to_ascii_lowercase)
        && left.port_or_known_default() == right.port_or_known_default()
}

fn is_redirect(status: StatusCode) -> bool {
    matches!(
        status,
        StatusCode::MOVED_PERMANENTLY
            | StatusCode::FOUND
            | StatusCode::SEE_OTHER
            | StatusCode::TEMPORARY_REDIRECT
            | StatusCode::PERMANENT_REDIRECT
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn response_cookies_merge_and_max_age_zero_removes_a_cookie() {
        let initial = "session=old; theme=dark";
        let merged = merge_set_cookies(
            Some(initial),
            &[
                "session=new; Path=/; Secure".into(),
                "visitor=abc; HttpOnly".into(),
            ],
        ).unwrap();
        assert!(merged.contains("session=new"));
        assert!(merged.contains("theme=dark"));
        assert!(merged.contains("visitor=abc"));

        let removed = merge_set_cookies(
            Some(&merged),
            &["session=; Max-Age=0; Path=/".into()],
        ).unwrap();
        assert!(!removed.contains("session="));
        assert!(removed.contains("visitor=abc"));
    }

    #[test]
    fn source_hosts_allow_parent_subdomains_but_not_lookalikes() {
        let allowed = ["example.org".to_owned()].into();
        assert!(host_is_allowed("example.org", &allowed));
        assert!(host_is_allowed("img.cdn.example.org", &allowed));
        assert!(!host_is_allowed("example.org.attacker.test", &allowed));
    }

    #[test]
    fn credentials_reject_invalid_and_hop_by_hop_headers() {
        let mut credentials = SourceCredentials::default();
        credentials.headers.insert("User-Agent".into(), "Kon/1.0".into());
        credentials.host_headers.insert(
            "reader.example.org".into(),
            [("Cookie".into(), "session=abc".into())].into(),
        );
        assert!(validate_credentials(&credentials).is_ok());
        credentials.headers.insert("Host".into(), "attacker.test".into());
        assert!(validate_credentials(&credentials).is_err());
        credentials.headers.remove("Host");
        credentials.headers.insert("X-Test".into(), "line1\r\nInjected: yes".into());
        assert!(validate_credentials(&credentials).is_err());
    }

    #[test]
    fn sensitive_credentials_are_not_sent_to_unrelated_approved_hosts() {
        let credentials = SourceCredentials {
            headers: [
                ("User-Agent".into(), "Kon/1.0".into()),
                ("Cookie".into(), "session=source".into()),
            ].into(),
            host_headers: [
                ("api.example.org".into(), [
                    ("Authorization".into(), "Bearer api-secret".into())
                ].into())
            ].into(),
        };

        let base_headers = credentials_to_headers(
            &credentials,
            "reader.example.org",
            Some("reader.example.org"),
        ).unwrap();
        assert!(base_headers.contains_key("cookie"));
        assert!(base_headers.contains_key("user-agent"));
        assert!(!base_headers.contains_key("authorization"));

        let cdn_headers = credentials_to_headers(
            &credentials,
            "images.example.org",
            Some("reader.example.org"),
        ).unwrap();
        assert!(!cdn_headers.contains_key("cookie"));
        assert!(cdn_headers.contains_key("user-agent"));

        let api_headers = credentials_to_headers(
            &credentials,
            "api.example.org",
            Some("reader.example.org"),
        ).unwrap();
        assert_eq!(api_headers.get("authorization").unwrap(), "Bearer api-secret");
    }

    #[test]
    fn cross_origin_redirects_do_not_forward_session_credentials() {
        let left = Url::parse("https://reader.example.org/path").unwrap();
        let right = Url::parse("https://cdn.example.org/image").unwrap();
        assert!(!same_origin(&left, &right));
        assert!(same_origin(&left, &Url::parse("https://reader.example.org/next").unwrap()));
    }

    #[test]
    fn source_policy_rejects_unapproved_or_plain_http_destinations() {
        let policy = SourceRequestPolicy {
            allowed_hosts: ["reader.example.org".to_owned()].into(),
            allow_insecure_http: false,
            max_response_bytes: 1024,
            max_redirects: 4,
            minimum_interval: Duration::ZERO,
        };
        assert!(policy.validate("https://reader.example.org/manga").is_ok());
        assert!(policy.validate("http://reader.example.org/manga").is_err());
        assert!(policy.validate("https://unlisted.example.org/manga").is_err());
    }
}
