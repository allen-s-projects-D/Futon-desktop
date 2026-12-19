//! Encrypted SQLite library, source catalogue, history, and sync-preservation store.
//!
//! SQLCipher protects the complete database, including history and metadata. The key
//! is held in Linux Secret Service; opening the database without that keyring fails.

use crate::library::{
    ChapterId, ChapterMetadata, ReadingProgress, SourceId, WorkId, WorkMetadata,
};
use crate::secrets::LinuxSecretStore;
use crate::moderation::ModerationProfile;
use crate::reader::ReaderPreferences;
use crate::source::SourceDescriptor;
use crate::sync::api::SyncVaultItem;
use crate::sync::snapshot::VaultSnapshotDocument;
use crate::{KonError, Result};
use rusqlite::{Connection, OptionalExtension, params};
use serde_json::Value;
use std::collections::{BTreeMap, BTreeSet};
use std::fmt::Write as _;
use std::fs::{self, OpenOptions};
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tokio::sync::Semaphore;
use zeroize::{Zeroize, Zeroizing};

const CONNECTION_POOL_SIZE: usize = 4;
const SCHEMA_VERSION: u32 = 1;

#[derive(Clone, Debug, Default)]
pub struct SyncCheckpoint {
    pub vault_version: Option<i64>,
    pub items_since_timestamp: i64,
    pub last_local_push_timestamp: i64,
    pub last_sync_timestamp: i64,
    pub known_bookmark_ids: BTreeSet<String>,
}

#[derive(Clone, Debug)]
pub struct StoredSyncTombstone {
    pub record_id: String,
    pub deleted_at: i64,
    pub payload: Value,
}

#[derive(Clone)]
pub struct LibraryDatabase {
    pool: Arc<ConnectionPool>,
}

struct ConnectionPool {
    path: PathBuf,
    key: Arc<Zeroizing<[u8; 32]>>,
    idle: Mutex<Vec<Connection>>,
    permits: Arc<Semaphore>,
}

struct ConnectionLease {
    pool: Arc<ConnectionPool>,
    connection: Option<Connection>,
}

#[derive(Clone, Debug)]
pub struct RecentHistoryEntry {
    pub work: WorkMetadata,
    pub progress: ReadingProgress,
}

impl LibraryDatabase {
    /// Opens a per-user encrypted database. A missing or locked Secret Service is fatal;
    /// there is deliberately no plaintext database or file-based key fallback.
    pub async fn open_with_secret_service(
        path: impl AsRef<Path>,
        secret_store: &LinuxSecretStore,
        account_id: &str,
    ) -> Result<Self> {
        let key = secret_store.get_or_create_database_key(account_id).await?;
        Self::open_encrypted(path, key).await
    }

    /// Opens the SQLCipher database using a key obtained from a secure key store.
    /// This is exposed for tests and for deployments with a different secure key provider.
    pub async fn open_encrypted(
        path: impl AsRef<Path>,
        key: Zeroizing<[u8; 32]>,
    ) -> Result<Self> {
        let path = path.as_ref().to_path_buf();
        if path.as_os_str().is_empty() || path == Path::new(":memory:") {
            return Err(KonError::InvalidConfiguration(
                "Kon requires a persistent file path for its encrypted library database".into(),
            ));
        }

        let key = Arc::new(key);
        let setup_path = path.clone();
        let setup_key = Arc::clone(&key);

        let connections = tokio::task::spawn_blocking(move || {
            prepare_private_database_path(&setup_path)?;
            let mut connections = Vec::with_capacity(CONNECTION_POOL_SIZE);

            let mut primary = open_connection(&setup_path, &setup_key)?;
            migrate(&mut primary)?;
            connections.push(primary);

            for _ in 1..CONNECTION_POOL_SIZE {
                connections.push(open_connection(&setup_path, &setup_key)?);
            }
            Ok::<_, KonError>(connections)
        })
        .await
        .map_err(|error| KonError::Task(error.to_string()))??;

        Ok(Self {
            pool: Arc::new(ConnectionPool {
                path,
                key,
                idle: Mutex::new(connections),
                permits: Arc::new(Semaphore::new(CONNECTION_POOL_SIZE)),
            }),
        })
    }

    async fn with_connection<T, F>(&self, operation: F) -> Result<T>
    where
        T: Send + 'static,
        F: FnOnce(&Connection) -> Result<T> + Send + 'static,
    {
        let permit = Arc::clone(&self.pool.permits)
            .acquire_owned()
            .await
            .map_err(|error| KonError::Task(error.to_string()))?;
        let pool = Arc::clone(&self.pool);

        tokio::task::spawn_blocking(move || {
            let _permit = permit;
            let lease = ConnectionLease::acquire(pool)?;
            operation(lease.connection())
        })
        .await
        .map_err(|error| KonError::Task(error.to_string()))?
    }

    pub async fn upsert_source(&self, source: SourceDescriptor, now: i64) -> Result<()> {
        self.with_connection(move |connection| {
            let capabilities = serde_json::to_string(&source.capabilities)?;
            connection.execute(
                "INSERT INTO sources (
                    source_id, name, base_url, language, version, capabilities_json,
                    enabled, installed_at, updated_at
                 ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, 1, ?7, ?7)
                 ON CONFLICT(source_id) DO UPDATE SET
                    name = excluded.name,
                    base_url = excluded.base_url,
                    language = excluded.language,
                    version = excluded.version,
                    capabilities_json = excluded.capabilities_json,
                    updated_at = excluded.updated_at",
                params![
                    source.id.0,
                    source.name,
                    source.base_url,
                    source.language,
                    source.version,
                    capabilities,
                    now
                ],
            )?;
            Ok(())
        })
        .await
    }

    pub async fn upsert_work(&self, work: WorkMetadata, now: i64) -> Result<()> {
        self.with_connection(move |connection| {
            let metadata = serde_json::to_string(&work)?;
            let origin = serde_json::json!({
                "kind": "source_parser",
                "source_id": work.id.source_id.0,
                "observed_at": now
            });
            connection.execute(
                "INSERT INTO works (
                    source_id, remote_id, kind, title, canonical_url, public_url,
                    cover_url, content_rating, rating, metadata_json, metadata_origin_json,
                    created_at, updated_at
                 ) VALUES (?1, ?2, 'manga', ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?11)
                 ON CONFLICT(source_id, remote_id) DO UPDATE SET
                    title = excluded.title,
                    canonical_url = excluded.canonical_url,
                    public_url = excluded.public_url,
                    cover_url = excluded.cover_url,
                    content_rating = excluded.content_rating,
                    rating = excluded.rating,
                    metadata_json = excluded.metadata_json,
                    metadata_origin_json = excluded.metadata_origin_json,
                    updated_at = excluded.updated_at",
                params![
                    work.id.source_id.0,
                    work.id.remote_id,
                    work.title,
                    work.canonical_url,
                    work.public_url,
                    work.cover_url,
                    work.content_rating
                        .as_ref()
                        .map(serde_json::to_string)
                        .transpose()?,
                    work.rating,
                    metadata,
                    serde_json::to_string(&origin)?,
                    now
                ],
            )?;
            Ok(())
        })
        .await
    }

    pub async fn upsert_chapter(&self, chapter: ChapterMetadata, now: i64) -> Result<()> {
        self.with_connection(move |connection| {
            let metadata = serde_json::to_string(&chapter)?;
            connection.execute(
                "INSERT INTO chapters (
                    source_id, work_remote_id, chapter_remote_id, title,
                    chapter_number, source_url, published_at, metadata_json,
                    created_at, updated_at
                 ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?9)
                 ON CONFLICT(source_id, work_remote_id, chapter_remote_id) DO UPDATE SET
                    title = excluded.title,
                    chapter_number = excluded.chapter_number,
                    source_url = excluded.source_url,
                    published_at = excluded.published_at,
                    metadata_json = excluded.metadata_json,
                    updated_at = excluded.updated_at",
                params![
                    chapter.id.work_id.source_id.0,
                    chapter.id.work_id.remote_id,
                    chapter.id.remote_id,
                    chapter.title,
                    chapter.number,
                    chapter.url,
                    chapter.published_at,
                    metadata,
                    now
                ],
            )?;
            Ok(())
        })
        .await
    }

    pub async fn save_progress(&self, progress: ReadingProgress) -> Result<()> {
        if !progress.percent.is_finite()
            || !(0.0..=1.0).contains(&progress.percent)
            || !progress.scroll_offset.is_finite()
            || progress.scroll_offset < 0.0
        {
            return Err(KonError::InvalidConfiguration(
                "reading progress must contain finite, non-negative offsets and a 0–1 percentage"
                    .into(),
            ));
        }

        self.with_connection(move |connection| {
            connection.execute(
                "INSERT INTO reading_history (
                    source_id, work_remote_id, chapter_remote_id, page_index,
                    scroll_offset, percent, completed, updated_at
                 ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8)
                 ON CONFLICT(source_id, work_remote_id) DO UPDATE SET
                    chapter_remote_id = excluded.chapter_remote_id,
                    page_index = excluded.page_index,
                    scroll_offset = excluded.scroll_offset,
                    percent = excluded.percent,
                    completed = excluded.completed,
                    updated_at = excluded.updated_at",
                params![
                    progress.chapter_id.work_id.source_id.0,
                    progress.chapter_id.work_id.remote_id,
                    progress.chapter_id.remote_id,
                    progress.page_index,
                    progress.scroll_offset,
                    progress.percent,
                    progress.completed,
                    progress.updated_at
                ],
            )?;
            Ok(())
        })
        .await
    }

    pub async fn get_progress(&self, work: WorkId) -> Result<Option<ReadingProgress>> {
        self.with_connection(move |connection| {
            connection
                .query_row(
                    "SELECT chapter_remote_id, page_index, scroll_offset, percent,
                            completed, updated_at
                     FROM reading_history
                     WHERE source_id = ?1 AND work_remote_id = ?2",
                    params![work.source_id.0, work.remote_id],
                    |row| {
                        Ok(ReadingProgress {
                            chapter_id: ChapterId {
                                work_id: work.clone(),
                                remote_id: row.get(0)?,
                            },
                            page_index: row.get(1)?,
                            scroll_offset: row.get(2)?,
                            percent: row.get(3)?,
                            completed: row.get(4)?,
                            updated_at: row.get(5)?,
                        })
                    },
                )
                .optional()
                .map_err(Into::into)
        })
        .await
    }

    pub async fn get_work(&self, work: WorkId) -> Result<Option<WorkMetadata>> {
        self.with_connection(move |connection| {
            connection
                .query_row(
                    "SELECT metadata_json FROM works
                     WHERE source_id = ?1 AND remote_id = ?2",
                    params![work.source_id.0, work.remote_id],
                    |row| row.get::<_, String>(0),
                )
                .optional()?
                .map(|json| serde_json::from_str(&json).map_err(Into::into))
                .transpose()
        })
        .await
    }

    pub async fn recent_history(&self, limit: u32) -> Result<Vec<RecentHistoryEntry>> {
        let limit = limit.clamp(1, 10_000);
        self.with_connection(move |connection| {
            let mut statement = connection.prepare(
                "SELECT w.metadata_json, h.source_id, h.work_remote_id,
                        h.chapter_remote_id, h.page_index, h.scroll_offset,
                        h.percent, h.completed, h.updated_at
                 FROM reading_history h
                 JOIN works w
                   ON w.source_id = h.source_id AND w.remote_id = h.work_remote_id
                 ORDER BY h.updated_at DESC
                 LIMIT ?1",
            )?;
            let rows = statement.query_map([limit], |row| {
                let metadata_json: String = row.get(0)?;
                let source_id: String = row.get(1)?;
                let work_remote_id: String = row.get(2)?;
                let chapter_remote_id: String = row.get(3)?;
                Ok((
                    metadata_json,
                    ReadingProgress {
                        chapter_id: ChapterId {
                            work_id: WorkId {
                                source_id: SourceId(source_id),
                                remote_id: work_remote_id,
                            },
                            remote_id: chapter_remote_id,
                        },
                        page_index: row.get(4)?,
                        scroll_offset: row.get(5)?,
                        percent: row.get(6)?,
                        completed: row.get(7)?,
                        updated_at: row.get(8)?,
                    },
                ))
            })?;

            let mut result = Vec::new();
            for row in rows {
                let (metadata, progress) = row?;
                result.push(RecentHistoryEntry {
                    work: serde_json::from_str(&metadata)?,
                    progress,
                });
            }
            Ok(result)
        })
        .await
    }

    /// Retains unrecognized Futon snapshot sections in the encrypted local database.
    pub async fn store_sync_section(&self, name: String, value: Value, updated_at: i64) -> Result<()> {
        if name.is_empty() || name.len() > 128 {
            return Err(KonError::InvalidConfiguration(
                "sync section names must contain 1–128 bytes".into(),
            ));
        }

        self.with_connection(move |connection| {
            connection.execute(
                "INSERT INTO sync_sections (section_name, payload_json, updated_at)
                 VALUES (?1, ?2, ?3)
                 ON CONFLICT(section_name) DO UPDATE SET
                    payload_json = excluded.payload_json,
                    updated_at = excluded.updated_at",
                params![name, serde_json::to_string(&value)?, updated_at],
            )?;
            Ok(())
        })
        .await
    }

    pub async fn load_sync_sections(&self) -> Result<BTreeMap<String, Value>> {
        self.with_connection(move |connection| {
            let mut statement = connection.prepare(
                "SELECT section_name, payload_json FROM sync_sections ORDER BY section_name",
            )?;
            let rows = statement.query_map([], |row| {
                Ok((row.get::<_, String>(0)?, row.get::<_, String>(1)?))
            })?;
            let mut sections = BTreeMap::new();
            for row in rows {
                let (name, payload) = row?;
                sections.insert(name, serde_json::from_str(&payload)?);
            }
            Ok(sections)
        })
        .await
    }

    /// Atomically persists the result of a completed sync page/batch. The cursor
    /// is advanced only in the same SQLCipher transaction that stores opaque records
    /// and removes server-acknowledged tombstones.
    pub async fn persist_sync_result(
        &self,
        server_url: String,
        user_id: String,
        checkpoint: SyncCheckpoint,
        document: VaultSnapshotDocument,
        opaque_items: Vec<SyncVaultItem>,
        acknowledged_tombstones: Vec<String>,
    ) -> Result<()> {
        validate_sync_identity(&server_url, &user_id)?;
        validate_checkpoint(&checkpoint)?;
        for item in &opaque_items {
            validate_opaque_item(&user_id, item)?;
        }

        self.with_connection(move |connection| {
            run_immediate_transaction(connection, || {
                connection.execute(
                    "INSERT INTO sync_state (
                        server_url, user_id, vault_version, items_since_timestamp,
                        last_local_push_timestamp, last_sync_timestamp, known_bookmark_ids_json
                     ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)
                     ON CONFLICT(server_url, user_id) DO UPDATE SET
                        vault_version = MAX(COALESCE(excluded.vault_version, sync_state.vault_version), sync_state.vault_version),
                        items_since_timestamp = MAX(
                            sync_state.items_since_timestamp,
                            excluded.items_since_timestamp
                        ),
                        last_local_push_timestamp = MAX(
                            sync_state.last_local_push_timestamp,
                            excluded.last_local_push_timestamp
                        ),
                        last_sync_timestamp = MAX(
                            sync_state.last_sync_timestamp,
                            excluded.last_sync_timestamp
                        ),
                        known_bookmark_ids_json = excluded.known_bookmark_ids_json",
                    params![
                        server_url,
                        user_id,
                        checkpoint.vault_version,
                        checkpoint.items_since_timestamp,
                        checkpoint.last_local_push_timestamp,
                        checkpoint.last_sync_timestamp,
                        serde_json::to_string(&checkpoint.known_bookmark_ids)?
                    ],
                )?;

                connection.execute(
                    "INSERT INTO sync_snapshots (server_url, user_id, document_json, updated_at)
                     VALUES (?1, ?2, ?3, ?4)
                     ON CONFLICT(server_url, user_id) DO UPDATE SET
                        document_json = excluded.document_json,
                        updated_at = excluded.updated_at",
                    params![
                        server_url,
                        user_id,
                        serde_json::to_string(&document)?,
                        checkpoint.last_sync_timestamp
                    ],
                )?;

                for item in opaque_items {
                    connection.execute(
                        "INSERT INTO opaque_sync_items (
                            user_id, record_id, encrypted_payload, version,
                            deleted_at, created_at, updated_at
                         ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)
                         ON CONFLICT(user_id, record_id) DO UPDATE SET
                            encrypted_payload = CASE
                                WHEN excluded.version >= opaque_sync_items.version
                                THEN excluded.encrypted_payload
                                ELSE opaque_sync_items.encrypted_payload
                            END,
                            deleted_at = CASE
                                WHEN excluded.version >= opaque_sync_items.version
                                THEN excluded.deleted_at
                                ELSE opaque_sync_items.deleted_at
                            END,
                            version = MAX(opaque_sync_items.version, excluded.version),
                            created_at = MIN(opaque_sync_items.created_at, excluded.created_at),
                            updated_at = MAX(opaque_sync_items.updated_at, excluded.updated_at)",
                        params![
                            user_id,
                            item.id,
                            item.encrypted_payload,
                            item.version,
                            item.deleted_at,
                            item.created_at,
                            item.updated_at
                        ],
                    )?;
                }

                for record_id in acknowledged_tombstones {
                    connection.execute(
                        "DELETE FROM sync_tombstones WHERE record_id = ?1",
                        [record_id],
                    )?;
                }
                Ok(())
            })
        })
        .await
    }

    pub async fn load_sync_document(
        &self,
        server_url: String,
        user_id: String,
    ) -> Result<Option<VaultSnapshotDocument>> {
        validate_sync_identity(&server_url, &user_id)?;
        self.with_connection(move |connection| {
            connection
                .query_row(
                    "SELECT document_json FROM sync_snapshots
                     WHERE server_url = ?1 AND user_id = ?2",
                    params![server_url, user_id],
                    |row| row.get::<_, String>(0),
                )
                .optional()?
                .map(|document| serde_json::from_str(&document).map_err(KonError::from))
                .transpose()
        })
        .await
    }

    pub async fn load_sync_checkpoint(
        &self,
        server_url: String,
        user_id: String,
    ) -> Result<Option<SyncCheckpoint>> {
        validate_sync_identity(&server_url, &user_id)?;
        self.with_connection(move |connection| {
            connection
                .query_row(
                    "SELECT vault_version, items_since_timestamp,
                            last_local_push_timestamp, last_sync_timestamp, known_bookmark_ids_json
                     FROM sync_state
                     WHERE server_url = ?1 AND user_id = ?2",
                    params![server_url, user_id],
                    |row| {
                        Ok(SyncCheckpoint {
                            vault_version: row.get(0)?,
                            items_since_timestamp: row.get(1)?,
                            last_local_push_timestamp: row.get(2)?,
                            last_sync_timestamp: row.get(3)?,
                            known_bookmark_ids: serde_json::from_str(&row.get::<_, String>(4)?)
                                .map_err(|error| rusqlite::Error::FromSqlConversionFailure(
                                    4,
                                    rusqlite::types::Type::Text,
                                    Box::new(error),
                                ))?,
                        })
                    },
                )
                .optional()
                .map_err(Into::into)
        })
        .await
    }

    /// Persists unknown / future Android record types as encrypted envelopes. Kon
    /// cannot inspect their payloads, but it can retain them for a future compatible
    /// version without decrypting or rewriting their AAD-bound contents.
    pub async fn store_opaque_sync_items(
        &self,
        user_id: String,
        items: Vec<SyncVaultItem>,
    ) -> Result<()> {
        if user_id.is_empty() || user_id.len() > 512 {
            return Err(KonError::InvalidConfiguration("invalid sync account ID".into()));
        }
        for item in &items {
            validate_opaque_item(&user_id, item)?;
        }

        self.with_connection(move |connection| {
            run_immediate_transaction(connection, || {
                for item in items {
                    connection.execute(
                        "INSERT INTO opaque_sync_items (
                            user_id, record_id, encrypted_payload, version,
                            deleted_at, created_at, updated_at
                         ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)
                         ON CONFLICT(user_id, record_id) DO UPDATE SET
                            encrypted_payload = CASE
                                WHEN excluded.version >= opaque_sync_items.version
                                THEN excluded.encrypted_payload
                                ELSE opaque_sync_items.encrypted_payload
                            END,
                            deleted_at = CASE
                                WHEN excluded.version >= opaque_sync_items.version
                                THEN excluded.deleted_at
                                ELSE opaque_sync_items.deleted_at
                            END,
                            version = MAX(opaque_sync_items.version, excluded.version),
                            created_at = MIN(opaque_sync_items.created_at, excluded.created_at),
                            updated_at = MAX(opaque_sync_items.updated_at, excluded.updated_at)",
                        params![
                            user_id,
                            item.id,
                            item.encrypted_payload,
                            item.version,
                            item.deleted_at,
                            item.created_at,
                            item.updated_at
                        ],
                    )?;
                }
                Ok(())
            })
        })
        .await
    }

    pub async fn load_opaque_sync_items(&self, user_id: String) -> Result<Vec<SyncVaultItem>> {
        if user_id.is_empty() || user_id.len() > 512 {
            return Err(KonError::InvalidConfiguration("invalid sync account ID".into()));
        }
        self.with_connection(move |connection| {
            let mut statement = connection.prepare(
                "SELECT record_id, encrypted_payload, version, deleted_at, created_at, updated_at
                 FROM opaque_sync_items WHERE user_id = ?1 ORDER BY updated_at, record_id",
            )?;
            let rows = statement.query_map([&user_id], |row| {
                Ok(SyncVaultItem {
                    id: row.get(0)?,
                    user_id: Some(user_id.clone()),
                    encrypted_payload: row.get(1)?,
                    version: row.get(2)?,
                    deleted_at: row.get(3)?,
                    created_at: row.get(4)?,
                    updated_at: row.get(5)?,
                })
            })?;
            let mut result = Vec::new();
            for row in rows {
                result.push(row?);
            }
            Ok(result)
        })
        .await
    }

    pub async fn remove_opaque_sync_item(&self, user_id: String, record_id: String) -> Result<bool> {
        self.with_connection(move |connection| {
            Ok(connection.execute(
                "DELETE FROM opaque_sync_items WHERE user_id = ?1 AND record_id = ?2",
                params![user_id, record_id],
            )? > 0)
        })
        .await
    }

    pub async fn save_reader_preferences(
        &self,
        preferences: ReaderPreferences,
        updated_at: i64,
    ) -> Result<()> {
        preferences.validate().map_err(|error| {
            KonError::InvalidConfiguration(error.to_string())
        })?;
        self.with_connection(move |connection| {
            connection.execute(
                "INSERT INTO reader_preferences (profile_id, preferences_json, updated_at)
                 VALUES ('default', ?1, ?2)
                 ON CONFLICT(profile_id) DO UPDATE SET
                    preferences_json = excluded.preferences_json,
                    updated_at = excluded.updated_at",
                params![serde_json::to_string(&preferences)?, updated_at],
            )?;
            Ok(())
        })
        .await
    }

    pub async fn load_reader_preferences(&self) -> Result<ReaderPreferences> {
        self.with_connection(move |connection| {
            connection
                .query_row(
                    "SELECT preferences_json FROM reader_preferences WHERE profile_id = 'default'",
                    [],
                    |row| row.get::<_, String>(0),
                )
                .optional()?
                .map(|value| serde_json::from_str::<ReaderPreferences>(&value).map_err(KonError::from))
                .transpose()
                .map(|preferences| preferences.unwrap_or_default())
        })
        .await
    }

    pub async fn save_moderation_profile(
        &self,
        profile: ModerationProfile,
        updated_at: i64,
    ) -> Result<()> {
        profile.validate().map_err(|error| {
            KonError::InvalidConfiguration(error.to_string())
        })?;
        self.with_connection(move |connection| {
            connection.execute(
                "INSERT INTO content_policy (profile_id, profile_json, updated_at)
                 VALUES ('default', ?1, ?2)
                 ON CONFLICT(profile_id) DO UPDATE SET
                    profile_json = excluded.profile_json,
                    updated_at = excluded.updated_at",
                params![serde_json::to_string(&profile)?, updated_at],
            )?;
            Ok(())
        })
        .await
    }

    pub async fn load_moderation_profile(&self) -> Result<ModerationProfile> {
        self.with_connection(move |connection| {
            connection
                .query_row(
                    "SELECT profile_json FROM content_policy WHERE profile_id = 'default'",
                    [],
                    |row| row.get::<_, String>(0),
                )
                .optional()?
                .map(|value| serde_json::from_str::<ModerationProfile>(&value).map_err(Into::into))
                .transpose()
                .map(|profile| profile.unwrap_or_default())
        })
        .await
    }

    pub async fn record_tombstone(
        &self,
        record_id: String,
        deleted_at: i64,
        payload: Value,
    ) -> Result<()> {
        if record_id.is_empty() || record_id.len() > 512 || deleted_at <= 0 {
            return Err(KonError::InvalidConfiguration(
                "sync tombstones require a record ID and positive deletion timestamp".into(),
            ));
        }

        self.with_connection(move |connection| {
            connection.execute(
                "INSERT INTO sync_tombstones (record_id, deleted_at, payload_json)
                 VALUES (?1, ?2, ?3)
                 ON CONFLICT(record_id) DO UPDATE SET
                    payload_json = CASE
                        WHEN excluded.deleted_at >= sync_tombstones.deleted_at
                        THEN excluded.payload_json
                        ELSE sync_tombstones.payload_json
                    END,
                    deleted_at = MAX(sync_tombstones.deleted_at, excluded.deleted_at)",
                params![record_id, deleted_at, serde_json::to_string(&payload)?],
            )?;
            Ok(())
        })
        .await
    }

    pub async fn load_tombstones(&self) -> Result<Vec<StoredSyncTombstone>> {
        self.with_connection(move |connection| {
            let mut statement = connection.prepare(
                "SELECT record_id, deleted_at, payload_json
                 FROM sync_tombstones ORDER BY deleted_at, record_id",
            )?;
            let rows = statement.query_map([], |row| {
                let payload: String = row.get(2)?;
                Ok((
                    row.get::<_, String>(0)?,
                    row.get::<_, i64>(1)?,
                    payload,
                ))
            })?;
            let mut tombstones = Vec::new();
            for row in rows {
                let (record_id, deleted_at, payload) = row?;
                tombstones.push(StoredSyncTombstone {
                    record_id,
                    deleted_at,
                    payload: serde_json::from_str(&payload)?,
                });
            }
            Ok(tombstones)
        })
        .await
    }

}

impl ConnectionPool {
    fn acquire(pool: Arc<Self>) -> Result<ConnectionLease> {
        let idle_connection = pool
            .idle
            .lock()
            .map_err(|_| KonError::Task("database connection pool was poisoned".into()))?
            .pop();
        let connection = match idle_connection {
            Some(connection) => connection,
            None => open_connection(&pool.path, &pool.key)?,
        };

        Ok(ConnectionLease {
            pool,
            connection: Some(connection),
        })
    }
}

impl ConnectionLease {
    fn acquire(pool: Arc<ConnectionPool>) -> Result<Self> {
        ConnectionPool::acquire(pool)
    }

    fn connection(&self) -> &Connection {
        self.connection.as_ref().expect("leased connection is present")
    }
}

impl Drop for ConnectionLease {
    fn drop(&mut self) {
        if let Some(connection) = self.connection.take() {
            if let Ok(mut idle) = self.pool.idle.lock() {
                idle.push(connection);
            }
        }
    }
}


fn validate_sync_identity(server_url: &str, user_id: &str) -> Result<()> {
    let parsed = url::Url::parse(server_url)
        .map_err(|_| KonError::InvalidConfiguration("invalid sync server URL".into()))?;
    if server_url.len() > 2_048
        || parsed.scheme() != "https"
        || parsed.host_str().is_none()
        || !parsed.username().is_empty()
        || parsed.password().is_some()
        || parsed.query().is_some()
        || parsed.fragment().is_some()
        || user_id.is_empty()
        || user_id.len() > 512
    {
        return Err(KonError::InvalidConfiguration(
            "sync state requires an HTTPS server URL without credentials, query, or fragment and a valid account ID".into(),
        ));
    }
    Ok(())
}

fn validate_checkpoint(checkpoint: &SyncCheckpoint) -> Result<()> {
    if checkpoint.vault_version.is_some_and(|value| value < 0)
        || checkpoint.items_since_timestamp < 0
        || checkpoint.last_local_push_timestamp < 0
        || checkpoint.last_sync_timestamp < 0
    {
        return Err(KonError::InvalidConfiguration(
            "sync checkpoint counters and timestamps cannot be negative".into(),
        ));
    }
    Ok(())
}

fn validate_opaque_item(user_id: &str, item: &SyncVaultItem) -> Result<()> {
    if item.id.is_empty()
        || item.id.len() > 512
        || item.encrypted_payload.is_empty()
        || item.encrypted_payload.len() > 2 * 1024 * 1024
        || item.version < 0
        || item.created_at < 0
        || item.updated_at < 0
        || item.user_id.as_deref().is_some_and(|owner| owner != user_id)
    {
        return Err(KonError::InvalidEncryptedData(
            "invalid or account-mismatched opaque sync item".into(),
        ));
    }
    Ok(())
}

fn run_immediate_transaction<T>(
    connection: &Connection,
    operation: impl FnOnce() -> Result<T>,
) -> Result<T> {
    connection.execute_batch("BEGIN IMMEDIATE")?;
    match operation() {
        Ok(value) => match connection.execute_batch("COMMIT") {
            Ok(()) => Ok(value),
            Err(error) => {
                let _ = connection.execute_batch("ROLLBACK");
                Err(error.into())
            }
        },
        Err(error) => {
            let _ = connection.execute_batch("ROLLBACK");
            Err(error)
        }
    }
}

fn open_connection(path: &Path, key: &[u8; 32]) -> Result<Connection> {
    let connection = Connection::open(path)?;
    connection.busy_timeout(Duration::from_secs(10))?;

    let mut hex_key = String::with_capacity(64);
    for byte in key {
        write!(&mut hex_key, "{byte:02x}")
            .map_err(|_| KonError::Crypto)?;
    }
    let mut key_pragma = format!("PRAGMA key = \"x'{hex_key}'\";");
    let key_result = connection.execute_batch(&key_pragma);
    key_pragma.zeroize();
    hex_key.zeroize();
    key_result?;

    // Force SQLCipher to authenticate the key before any application query.
    let _: i64 = connection.query_row("SELECT count(*) FROM sqlite_master", [], |row| row.get(0))?;

    connection.execute_batch(
        "PRAGMA cipher_memory_security = ON;
         PRAGMA journal_mode = WAL;
         PRAGMA synchronous = FULL;
         PRAGMA foreign_keys = ON;
         PRAGMA secure_delete = ON;
         PRAGMA temp_store = MEMORY;",
    )?;
    Ok(connection)
}

fn prepare_private_database_path(path: &Path) -> Result<()> {
    if !path.is_absolute() {
        return Err(KonError::InvalidConfiguration(
            "the encrypted library database path must be absolute".into(),
        ));
    }
    let parent = path.parent().ok_or_else(|| {
        KonError::InvalidConfiguration("database path must have a parent directory".into())
    })?;
    fs::create_dir_all(parent)?;

    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        fs::set_permissions(parent, fs::Permissions::from_mode(0o700))?;
    }

    if let Ok(metadata) = fs::symlink_metadata(path) {
        if metadata.file_type().is_symlink() || !metadata.is_file() {
            return Err(KonError::InvalidConfiguration(
                "database path must be a regular file, not a symlink or special file".into(),
            ));
        }
    } else {
        let mut options = OpenOptions::new();
        options.write(true).create_new(true);
        #[cfg(unix)]
        {
            use std::os::unix::fs::OpenOptionsExt;
            options.mode(0o600);
        }
        match options.open(path) {
            Ok(file) => drop(file),
            Err(error) if error.kind() == std::io::ErrorKind::AlreadyExists => {}
            Err(error) => return Err(error.into()),
        }
    }

    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        fs::set_permissions(path, fs::Permissions::from_mode(0o600))?;
    }
    Ok(())
}

fn migrate(connection: &mut Connection) -> Result<()> {
    let version: u32 = connection.pragma_query_value(None, "user_version", |row| row.get(0))?;
    if version > SCHEMA_VERSION {
        return Err(KonError::InvalidConfiguration(format!(
            "library database schema {version} is newer than supported schema {SCHEMA_VERSION}"
        )));
    }
    if version == SCHEMA_VERSION {
        return Ok(());
    }

    connection.execute_batch(
        "BEGIN IMMEDIATE;

         CREATE TABLE sources (
             source_id TEXT PRIMARY KEY NOT NULL,
             name TEXT NOT NULL,
             base_url TEXT,
             language TEXT,
             version TEXT NOT NULL,
             capabilities_json TEXT NOT NULL,
             enabled INTEGER NOT NULL DEFAULT 1 CHECK (enabled IN (0, 1)),
             installed_at INTEGER NOT NULL,
             updated_at INTEGER NOT NULL
         );

         CREATE TABLE works (
             source_id TEXT NOT NULL,
             remote_id TEXT NOT NULL,
             kind TEXT NOT NULL DEFAULT 'manga',
             title TEXT NOT NULL,
             canonical_url TEXT,
             public_url TEXT,
             cover_url TEXT,
             content_rating TEXT,
             rating REAL,
             metadata_json TEXT NOT NULL,
             metadata_origin_json TEXT NOT NULL,
             created_at INTEGER NOT NULL,
             updated_at INTEGER NOT NULL,
             PRIMARY KEY (source_id, remote_id),
             FOREIGN KEY (source_id) REFERENCES sources(source_id) ON DELETE RESTRICT
         );

         CREATE INDEX works_title_idx ON works(title COLLATE NOCASE);
         CREATE INDEX works_source_title_idx ON works(source_id, title COLLATE NOCASE);

         CREATE TABLE chapters (
             source_id TEXT NOT NULL,
             work_remote_id TEXT NOT NULL,
             chapter_remote_id TEXT NOT NULL,
             title TEXT NOT NULL,
             chapter_number REAL,
             source_url TEXT,
             published_at INTEGER,
             metadata_json TEXT NOT NULL,
             created_at INTEGER NOT NULL,
             updated_at INTEGER NOT NULL,
             PRIMARY KEY (source_id, work_remote_id, chapter_remote_id),
             FOREIGN KEY (source_id, work_remote_id)
                 REFERENCES works(source_id, remote_id) ON DELETE CASCADE
         );

         CREATE INDEX chapters_work_idx
             ON chapters(source_id, work_remote_id, published_at DESC);

         CREATE TABLE reading_history (
             source_id TEXT NOT NULL,
             work_remote_id TEXT NOT NULL,
             chapter_remote_id TEXT NOT NULL,
             page_index INTEGER NOT NULL CHECK (page_index >= 0),
             scroll_offset REAL NOT NULL CHECK (scroll_offset >= 0),
             percent REAL NOT NULL CHECK (percent >= 0 AND percent <= 1),
             completed INTEGER NOT NULL CHECK (completed IN (0, 1)),
             updated_at INTEGER NOT NULL,
             PRIMARY KEY (source_id, work_remote_id),
             FOREIGN KEY (source_id, work_remote_id, chapter_remote_id)
                 REFERENCES chapters(source_id, work_remote_id, chapter_remote_id)
                 ON DELETE CASCADE
         );

         CREATE INDEX history_recent_idx ON reading_history(updated_at DESC);

         CREATE TABLE categories (
             sync_id TEXT PRIMARY KEY NOT NULL,
             title TEXT NOT NULL,
             sort_key INTEGER NOT NULL DEFAULT 0,
             order_name TEXT NOT NULL DEFAULT 'NEWEST',
             tracking_enabled INTEGER NOT NULL DEFAULT 1 CHECK (tracking_enabled IN (0, 1)),
             visible_in_library INTEGER NOT NULL DEFAULT 1 CHECK (visible_in_library IN (0, 1)),
             created_at INTEGER NOT NULL,
             updated_at INTEGER NOT NULL,
             deleted_at INTEGER
         );

         CREATE TABLE library_entries (
             source_id TEXT NOT NULL,
             work_remote_id TEXT NOT NULL,
             category_sync_id TEXT NOT NULL,
             sort_key INTEGER NOT NULL DEFAULT 0,
             pinned INTEGER NOT NULL DEFAULT 0 CHECK (pinned IN (0, 1)),
             created_at INTEGER NOT NULL,
             updated_at INTEGER NOT NULL,
             deleted_at INTEGER,
             PRIMARY KEY (source_id, work_remote_id, category_sync_id),
             FOREIGN KEY (source_id, work_remote_id)
                 REFERENCES works(source_id, remote_id) ON DELETE CASCADE,
             FOREIGN KEY (category_sync_id)
                 REFERENCES categories(sync_id) ON DELETE RESTRICT
         );

         CREATE INDEX library_category_idx
             ON library_entries(category_sync_id, deleted_at, sort_key);

         CREATE TABLE bookmarks (
             source_id TEXT NOT NULL,
             work_remote_id TEXT NOT NULL,
             chapter_remote_id TEXT NOT NULL,
             page_remote_id TEXT NOT NULL,
             page_index INTEGER NOT NULL CHECK (page_index >= 0),
             scroll_offset REAL NOT NULL DEFAULT 0,
             image_url TEXT,
             percent REAL NOT NULL DEFAULT 0 CHECK (percent >= 0 AND percent <= 1),
             created_at INTEGER NOT NULL,
             updated_at INTEGER NOT NULL,
             deleted_at INTEGER,
             PRIMARY KEY (source_id, work_remote_id, page_remote_id),
             FOREIGN KEY (source_id, work_remote_id, chapter_remote_id)
                 REFERENCES chapters(source_id, work_remote_id, chapter_remote_id)
                 ON DELETE CASCADE
         );

         CREATE INDEX bookmarks_work_idx
             ON bookmarks(source_id, work_remote_id, deleted_at);

         CREATE TABLE tags (
             source_id TEXT NOT NULL,
             tag_remote_id TEXT NOT NULL,
             title TEXT NOT NULL,
             kind TEXT,
             PRIMARY KEY (source_id, tag_remote_id)
         );

         CREATE TABLE work_tags (
             source_id TEXT NOT NULL,
             work_remote_id TEXT NOT NULL,
             tag_remote_id TEXT NOT NULL,
             PRIMARY KEY (source_id, work_remote_id, tag_remote_id),
             FOREIGN KEY (source_id, work_remote_id)
                 REFERENCES works(source_id, remote_id) ON DELETE CASCADE,
             FOREIGN KEY (source_id, tag_remote_id)
                 REFERENCES tags(source_id, tag_remote_id) ON DELETE CASCADE
         );

         CREATE TABLE download_jobs (
             task_id TEXT PRIMARY KEY NOT NULL,
             source_id TEXT NOT NULL,
             work_remote_id TEXT NOT NULL,
             chapter_remote_id TEXT NOT NULL,
             state TEXT NOT NULL,
             pages_completed INTEGER NOT NULL DEFAULT 0,
             pages_total INTEGER,
             output_uri TEXT,
             last_error TEXT,
             payload_json TEXT NOT NULL,
             created_at INTEGER NOT NULL,
             updated_at INTEGER NOT NULL,
             FOREIGN KEY (source_id, work_remote_id, chapter_remote_id)
                 REFERENCES chapters(source_id, work_remote_id, chapter_remote_id)
                 ON DELETE CASCADE
         );

         CREATE INDEX download_state_idx ON download_jobs(state, updated_at);

         CREATE TABLE sync_sections (
             section_name TEXT PRIMARY KEY NOT NULL,
             payload_json TEXT NOT NULL,
             updated_at INTEGER NOT NULL
         );

         CREATE TABLE sync_tombstones (
             record_id TEXT PRIMARY KEY NOT NULL,
             deleted_at INTEGER NOT NULL,
             payload_json TEXT NOT NULL
         );

         CREATE TABLE sync_state (
             server_url TEXT NOT NULL,
             user_id TEXT NOT NULL,
             vault_version INTEGER,
             items_since_timestamp INTEGER NOT NULL DEFAULT 0,
             last_local_push_timestamp INTEGER NOT NULL DEFAULT 0,
             last_sync_timestamp INTEGER NOT NULL DEFAULT 0,
             known_bookmark_ids_json TEXT NOT NULL DEFAULT '[]',
             PRIMARY KEY (server_url, user_id)
         );

         CREATE TABLE sync_snapshots (
             server_url TEXT NOT NULL,
             user_id TEXT NOT NULL,
             document_json TEXT NOT NULL,
             updated_at INTEGER NOT NULL,
             PRIMARY KEY (server_url, user_id)
         );

         CREATE TABLE opaque_sync_items (
             user_id TEXT NOT NULL,
             record_id TEXT NOT NULL,
             encrypted_payload TEXT NOT NULL,
             version INTEGER NOT NULL,
             deleted_at INTEGER,
             created_at INTEGER NOT NULL,
             updated_at INTEGER NOT NULL,
             PRIMARY KEY (user_id, record_id)
         );

         CREATE INDEX opaque_sync_updated_idx
             ON opaque_sync_items(user_id, updated_at);

         CREATE TABLE reader_preferences (
             profile_id TEXT PRIMARY KEY NOT NULL CHECK (profile_id = 'default'),
             preferences_json TEXT NOT NULL,
             updated_at INTEGER NOT NULL
         );

         CREATE TABLE content_policy (
             profile_id TEXT PRIMARY KEY NOT NULL CHECK (profile_id = 'default'),
             profile_json TEXT NOT NULL,
             updated_at INTEGER NOT NULL
         );

         CREATE TABLE provider_links (
             provider TEXT NOT NULL,
             provider_manga_id TEXT NOT NULL,
             source_id TEXT NOT NULL,
             work_remote_id TEXT NOT NULL,
             updated_at INTEGER NOT NULL,
             PRIMARY KEY (provider, provider_manga_id),
             FOREIGN KEY (source_id, work_remote_id)
                 REFERENCES works(source_id, remote_id) ON DELETE CASCADE
         );

         PRAGMA user_version = 1;
         COMMIT;",
    )?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::library::ContentRating;
    use crate::source::SourceCapabilities;
    use std::time::{SystemTime, UNIX_EPOCH};

    fn temp_database_path() -> PathBuf {
        let nonce = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        std::env::temp_dir()
            .join(format!("kon-sqlcipher-test-{}-{nonce}", std::process::id()))
            .join("library.db")
    }

    fn source(id: &str) -> SourceDescriptor {
        SourceDescriptor {
            id: SourceId(id.into()),
            name: format!("Source {id}"),
            base_url: Some(format!("https://{id}.example.test")),
            language: Some("en".into()),
            version: "1".into(),
            capabilities: SourceCapabilities {
                search: true,
                details: true,
                chapters: true,
                page_images: true,
                ..Default::default()
            },
        }
    }

    fn work(source_id: &str, remote_id: &str, title: &str) -> WorkMetadata {
        WorkMetadata {
            id: WorkId {
                source_id: SourceId(source_id.into()),
                remote_id: remote_id.into(),
            },
            title: title.into(),
            alternate_titles: Vec::new(),
            description: Some("A source-owned description".into()),
            canonical_url: Some(format!("https://{source_id}.example.test/{remote_id}")),
            public_url: None,
            cover_url: None,
            authors: vec!["Known Author".into()],
            artists: Vec::new(),
            tags: vec!["Action".into()],
            year: Some(2024),
            status: Some("ongoing".into()),
            rating: Some(8.4),
            content_rating: Some(ContentRating::Teen),
            fields: BTreeMap::new(),
        }
    }

    fn chapter(source_id: &str, work_id: &str, chapter_id: &str) -> ChapterMetadata {
        ChapterMetadata {
            id: ChapterId {
                work_id: WorkId {
                    source_id: SourceId(source_id.into()),
                    remote_id: work_id.into(),
                },
                remote_id: chapter_id.into(),
            },
            title: "Chapter 1".into(),
            number: Some(1.0),
            volume: None,
            published_at: Some(1_700_000_000),
            url: Some(format!(
                "https://{source_id}.example.test/{work_id}/{chapter_id}"
            )),
        }
    }

    fn progress(source_id: &str, work_id: &str, chapter_id: &str, page: u32) -> ReadingProgress {
        ReadingProgress {
            chapter_id: chapter(source_id, work_id, chapter_id).id,
            page_index: page,
            scroll_offset: 0.125,
            percent: 0.4,
            updated_at: 1_700_000_123,
            completed: false,
        }
    }

    #[tokio::test]
    async fn history_identity_includes_the_source_and_survives_database_reopen() {
        let path = temp_database_path();
        let key = Zeroizing::new([0xA5; 32]);
        let database = LibraryDatabase::open_encrypted(&path, key.clone()).await.unwrap();

        for id in ["source-a", "source-b"] {
            database.upsert_source(source(id), 1).await.unwrap();
            database.upsert_work(work(id, "42", &format!("Title from {id}")), 2).await.unwrap();
            database.upsert_chapter(chapter(id, "42", "chapter-1"), 3).await.unwrap();
        }

        database.save_progress(progress("source-a", "42", "chapter-1", 4)).await.unwrap();
        database.save_progress(progress("source-b", "42", "chapter-1", 9)).await.unwrap();

        // Titles and reading data must not appear as plaintext in the database or WAL.
        let marker = b"Title from source-a";
        for entry in fs::read_dir(path.parent().unwrap()).unwrap() {
            let entry = entry.unwrap();
            if entry.file_type().unwrap().is_file() {
                let bytes = fs::read(entry.path()).unwrap();
                assert!(
                    !bytes.windows(marker.len()).any(|window| window == marker),
                    "unencrypted user metadata found in {}",
                    entry.path().display()
                );
            }
        }

        let first = database.get_progress(WorkId {
            source_id: SourceId("source-a".into()),
            remote_id: "42".into(),
        }).await.unwrap().unwrap();
        let second = database.get_progress(WorkId {
            source_id: SourceId("source-b".into()),
            remote_id: "42".into(),
        }).await.unwrap().unwrap();

        assert_eq!(first.page_index, 4);
        assert_eq!(second.page_index, 9);
        assert_eq!(
            database.recent_history(10).await.unwrap().len(),
            2
        );

        drop(database);
        let reopened = LibraryDatabase::open_encrypted(&path, key).await.unwrap();
        assert_eq!(
            reopened.get_work(WorkId {
                source_id: SourceId("source-a".into()),
                remote_id: "42".into(),
            }).await.unwrap().unwrap().title,
            "Title from source-a"
        );

        drop(reopened);

        let _ = fs::remove_dir_all(path.parent().unwrap());
    }


    #[tokio::test]
    async fn opaque_items_checkpoints_and_tombstones_persist_together() {
        let path = temp_database_path();
        let database = LibraryDatabase::open_encrypted(&path, Zeroizing::new([0x63; 32]))
            .await
            .unwrap();

        database
            .record_tombstone(
                "future-record:17".into(),
                500,
                serde_json::json!({"type":"future_record_tombstone","deleted_at":500}),
            )
            .await
            .unwrap();

        let opaque = SyncVaultItem {
            id: "future_record:17".into(),
            user_id: Some("phone-user".into()),
            encrypted_payload: "v1.opaque.encrypted-payload".into(),
            version: 4,
            deleted_at: None,
            created_at: 100,
            updated_at: 400,
        };
        let checkpoint = SyncCheckpoint {
            vault_version: Some(8),
            items_since_timestamp: 450,
            last_local_push_timestamp: 425,
            last_sync_timestamp: 475,
            known_bookmark_ids: ["bookmark:42:9001".to_owned()].into(),
        };
        database
            .persist_sync_result(
                "https://sync.example.test".into(),
                "phone-user".into(),
                checkpoint,
                VaultSnapshotDocument::default(),
                vec![opaque],
                vec!["future-record:17".into()],
            )
            .await
            .unwrap();

        let restored = database
            .load_opaque_sync_items("phone-user".into())
            .await
            .unwrap();
        assert_eq!(restored.len(), 1);
        assert_eq!(restored[0].id, "future_record:17");
        assert_eq!(restored[0].encrypted_payload, "v1.opaque.encrypted-payload");
        assert_eq!(restored[0].version, 4);

        // A replayed/stale page must not overwrite a newer opaque envelope.
        database
            .store_opaque_sync_items(
                "phone-user".into(),
                vec![SyncVaultItem {
                    id: "future_record:17".into(),
                    user_id: Some("phone-user".into()),
                    encrypted_payload: "stale-envelope".into(),
                    version: 3,
                    deleted_at: Some(350),
                    created_at: 100,
                    updated_at: 350,
                }],
            )
            .await
            .unwrap();
        let still_newer = database
            .load_opaque_sync_items("phone-user".into())
            .await
            .unwrap();
        assert_eq!(still_newer[0].encrypted_payload, "v1.opaque.encrypted-payload");
        assert_eq!(still_newer[0].version, 4);

        let saved = database
            .load_sync_checkpoint(
                "https://sync.example.test".into(),
                "phone-user".into(),
            )
            .await
            .unwrap()
            .unwrap();
        assert_eq!(saved.vault_version, Some(8));
        assert_eq!(saved.items_since_timestamp, 450);
        assert_eq!(saved.last_local_push_timestamp, 425);
        assert!(saved.known_bookmark_ids.contains("bookmark:42:9001"));
        assert!(database
            .load_sync_document("https://sync.example.test".into(), "phone-user".into())
            .await
            .unwrap()
            .is_some());

        // The caller's acknowledged deletion must be removed in the same commit.
        assert!(database.load_tombstones().await.unwrap().is_empty());
        drop(database);
        let _ = fs::remove_dir_all(path.parent().unwrap());
    }

    #[tokio::test]
    async fn failed_sync_checkpoint_validation_does_not_advance_cursors() {
        let path = temp_database_path();
        let database = LibraryDatabase::open_encrypted(&path, Zeroizing::new([0x64; 32]))
            .await
            .unwrap();

        let result = database
            .persist_sync_result(
                "https://sync.example.test".into(),
                "phone-user".into(),
                SyncCheckpoint {
                    vault_version: Some(1),
                    items_since_timestamp: -1,
                    last_local_push_timestamp: 0,
                    last_sync_timestamp: 0,
                    known_bookmark_ids: BTreeSet::new(),
                },
                VaultSnapshotDocument::default(),
                Vec::new(),
                Vec::new(),
            )
            .await;
        assert!(result.is_err());
        assert!(
            database
                .load_sync_checkpoint(
                    "https://sync.example.test".into(),
                    "phone-user".into()
                )
                .await
                .unwrap()
                .is_none()
        );
        drop(database);
        let _ = fs::remove_dir_all(path.parent().unwrap());
    }

    #[tokio::test]
    async fn reader_preferences_are_persisted_and_validated() {
        let path = temp_database_path();
        let database = LibraryDatabase::open_encrypted(&path, Zeroizing::new([0x60; 32]))
            .await
            .unwrap();
        let preferences = ReaderPreferences {
            layout: crate::reader::ReaderLayout::DoubleSpread,
            direction: crate::reader::ReadingDirection::RightToLeft,
            palette: crate::reader::ReaderPalette::Sepia,
            e_ink_tones: 4,
            ..ReaderPreferences::default()
        };
        database.save_reader_preferences(preferences.clone(), 10).await.unwrap();
        let saved = database.load_reader_preferences().await.unwrap();
        assert_eq!(saved.layout, preferences.layout);
        assert_eq!(saved.direction, preferences.direction);
        assert_eq!(saved.palette, preferences.palette);
        assert_eq!(saved.e_ink_tones, 4);

        let mut invalid = ReaderPreferences::default();
        invalid.e_ink_tones = 3;
        assert!(database.save_reader_preferences(invalid, 11).await.is_err());

        drop(database);
        let _ = fs::remove_dir_all(path.parent().unwrap());
    }

    #[tokio::test]
    async fn moderation_preferences_are_persisted_in_the_encrypted_database() {
        let path = temp_database_path();
        let database = LibraryDatabase::open_encrypted(&path, Zeroizing::new([0x61; 32]))
            .await
            .unwrap();
        let profile = ModerationProfile {
            blocked_source_tags: vec!["spoiler".into()],
            minimum_confidence: 0.91,
            block_unknown_ratings: true,
            ..ModerationProfile::default()
        };
        database.save_moderation_profile(profile.clone(), 20).await.unwrap();
        assert_eq!(database.load_moderation_profile().await.unwrap().blocked_source_tags, profile.blocked_source_tags);
        drop(database);
        let _ = fs::remove_dir_all(path.parent().unwrap());
    }

    #[tokio::test]
    async fn encrypted_database_rejects_a_different_device_key() {
        let path = temp_database_path();
        let database = LibraryDatabase::open_encrypted(&path, Zeroizing::new([0x11; 32]))
            .await
            .unwrap();
        drop(database);

        let result = LibraryDatabase::open_encrypted(&path, Zeroizing::new([0x22; 32])).await;
        assert!(result.is_err());
        let _ = fs::remove_dir_all(path.parent().unwrap());
    }

    #[tokio::test]
    async fn unknown_phone_sections_are_kept_in_encrypted_local_storage() {
        let path = temp_database_path();
        let database = LibraryDatabase::open_encrypted(&path, Zeroizing::new([0x44; 32]))
            .await
            .unwrap();
        database.store_sync_section(
            "scrobbling".into(),
            serde_json::json!([{"provider":"anilist","opaque_phone_value":true}]),
            10,
        ).await.unwrap();

        let sections = database.load_sync_sections().await.unwrap();
        assert_eq!(sections["scrobbling"][0]["opaque_phone_value"], true);
        drop(database);
        let _ = fs::remove_dir_all(path.parent().unwrap());

    }
}
