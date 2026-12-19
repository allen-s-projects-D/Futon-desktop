//! Shared async HTTP transport. Tor uses SOCKS5H to keep target DNS resolution
//! on the proxy side instead of leaking DNS queries through the local resolver.

use crate::{KonError, Result};
use reqwest::{Client, Proxy};
use std::time::Duration;
use url::Url;

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum ProxyRoute {
    Direct,
    System,
    Http(String),
    Socks5h(String),
    Tor { endpoint: String },
}

#[derive(Clone, Debug)]
pub struct NetworkConfig {
    pub route: ProxyRoute,
    pub connect_timeout: Duration,
    pub request_timeout: Duration,
    pub idle_pool_timeout: Duration,
    pub max_idle_connections_per_host: usize,
}

impl Default for NetworkConfig {
    fn default() -> Self {
        Self {
            route: ProxyRoute::System,
            connect_timeout: Duration::from_secs(15),
            request_timeout: Duration::from_secs(90),
            idle_pool_timeout: Duration::from_secs(90),
            max_idle_connections_per_host: 8,
        }
    }
}

#[derive(Clone)]
pub struct NetworkClient {
    client: Client,
}

impl NetworkClient {
    pub fn new(config: &NetworkConfig) -> Result<Self> {
        if config.connect_timeout.is_zero()
            || config.request_timeout.is_zero()
            || config.max_idle_connections_per_host == 0
        {
            return Err(KonError::InvalidConfiguration(
                "network timeouts and connection-pool limits must be positive".into(),
            ));
        }

        let mut builder = Client::builder()
            .connect_timeout(config.connect_timeout)
            .timeout(config.request_timeout)
            .pool_idle_timeout(config.idle_pool_timeout)
            .pool_max_idle_per_host(config.max_idle_connections_per_host)
            .tcp_keepalive(Duration::from_secs(30))
            .http2_adaptive_window(true)
            .redirect(reqwest::redirect::Policy::limited(10))
            .user_agent(concat!("Kon/", env!("CARGO_PKG_VERSION")));

        match &config.route {
            ProxyRoute::Direct => builder = builder.no_proxy(),
            ProxyRoute::System => {}
            ProxyRoute::Http(address) => {
                validate_proxy_url(address, &["http", "https"])?;
                builder = builder.proxy(Proxy::all(address).map_err(|error| {
                    KonError::InvalidConfiguration(format!("invalid HTTP proxy: {error}"))
                })?);
            }
            ProxyRoute::Socks5h(address) => {
                validate_proxy_url(address, &["socks5h"])?;
                builder = builder.proxy(Proxy::all(address).map_err(|error| {
                    KonError::InvalidConfiguration(format!("invalid SOCKS5H proxy: {error}"))
                })?);
            }
            ProxyRoute::Tor { endpoint } => {
                validate_proxy_url(endpoint, &["socks5h"])?;
                builder = builder.proxy(Proxy::all(endpoint).map_err(|error| {
                    KonError::InvalidConfiguration(format!("invalid Tor SOCKS endpoint: {error}"))
                })?);
            }
        }

        Ok(Self { client: builder.build()? })
    }

    pub fn client(&self) -> Client {
        self.client.clone()
    }

    /// HTTP(S) destinations only; credentials must be supplied through a secure store.
    pub fn validate_destination(raw: &str) -> Result<Url> {
        let url = Url::parse(raw)?;
        if !matches!(url.scheme(), "https" | "http")
            || url.host_str().is_none()
            || !url.username().is_empty()
            || url.password().is_some()
        {
            return Err(KonError::InvalidUrl(
                "destination must be HTTP(S), have a host, and contain no embedded credentials".into(),
            ));
        }
        Ok(url)
    }
}

fn validate_proxy_url(raw: &str, allowed_schemes: &[&str]) -> Result<()> {
    let parsed = Url::parse(raw)
        .map_err(|error| KonError::InvalidConfiguration(format!("invalid proxy URL: {error}")))?;
    if !allowed_schemes.contains(&parsed.scheme())
        || parsed.host_str().is_none()
        || !parsed.username().is_empty()
        || parsed.password().is_some()
        || parsed.query().is_some()
        || parsed.fragment().is_some()
    {
        return Err(KonError::InvalidConfiguration(
            "proxy URL has an unsupported scheme, missing host, or embedded credentials".into(),
        ));
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn tor_route_requires_socks5h_remote_dns() {
        let mut config = NetworkConfig::default();
        config.route = ProxyRoute::Tor {
            endpoint: "socks5h://127.0.0.1:9050".into(),
        };
        assert!(NetworkClient::new(&config).is_ok());
        config.route = ProxyRoute::Tor {
            endpoint: "socks5://127.0.0.1:9050".into(),
        };
        assert!(NetworkClient::new(&config).is_err());
    }

    #[test]
    fn proxy_credentials_must_not_be_embedded_in_urls() {
        let mut config = NetworkConfig::default();
        config.route = ProxyRoute::Http("http://reader:secret@127.0.0.1:8080".into());
        assert!(NetworkClient::new(&config).is_err());
    }

    #[test]
    fn destination_validation_rejects_credentials_and_non_http_schemes() {
        assert!(NetworkClient::validate_destination("https://example.org/manga").is_ok());
        assert!(NetworkClient::validate_destination("https://user:pass@example.org").is_err());
        assert!(NetworkClient::validate_destination("file:///etc/passwd").is_err());
    }
}
