use thiserror::Error;

pub type Result<T, E = KonError> = std::result::Result<T, E>;

#[derive(Debug, Error)]
pub enum KonError {
    #[error("invalid configuration: {0}")]
    InvalidConfiguration(String),
    #[error("invalid URL: {0}")]
    InvalidUrl(String),
    #[error("cryptographic operation failed")]
    Crypto,
    #[error("invalid encrypted data: {0}")]
    InvalidEncryptedData(String),
    #[error("response exceeded the {limit}-byte limit")]
    PayloadTooLarge { limit: usize },
    #[error("sync server returned HTTP {status}: {message}")]
    SyncServer { status: u16, message: String },
    #[error("network request failed: {0}")]
    Network(#[from] reqwest::Error),
    #[error("serialization failed: {0}")]
    Serialization(#[from] serde_json::Error),
    #[error("I/O operation failed: {0}")]
    Io(#[from] std::io::Error),
    #[error("URL parser failed: {0}")]
    Url(#[from] url::ParseError),
    #[error("database operation failed: {0}")]
    Database(#[from] rusqlite::Error),
    #[error("secure secret storage is unavailable: {0}")]
    SecretStore(String),
    #[error("blocking task failed: {0}")]
    Task(String),
}
