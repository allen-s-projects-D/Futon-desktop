//! End-to-end Futon sync orchestration.
//!
//! The coordinator keeps the encrypted local snapshot, server version, granular cursor,
//! opaque Android records, and deletion tombstones consistent across restart and conflicts.

use crate::storage::{LibraryDatabase, SyncCheckpoint, StoredSyncTombstone};
use crate::sync::account::{SyncAccountService, SyncSession, SyncSnapshotDownload};
use crate::sync::granular::{SyncGranularRepository, SyncTombstone, merge_snapshots};
use crate::sync::snapshot::VaultSnapshotDocument;
use crate::{KonError, Result};
use std::sync::Arc;
use std::time::{SystemTime, UNIX_EPOCH};
use tokio::sync::Mutex;

const MAX_SNAPSHOT_CONFLICT_RETRIES: usize = 3;

#[derive(Clone, Debug)]
pub struct SyncReport {
    pub vault_version: Option<i64>,
    pub items_pulled: usize,
    pub items_pushed: usize,
    pub opaque_items_preserved: usize,
    pub tombstones_acknowledged: usize,
    pub completed_at: i64,
}

#[derive(Clone)]
pub struct SyncCoordinator {
    accounts: SyncAccountService,
    granular: SyncGranularRepository,
    database: LibraryDatabase,
    sync_lock: Arc<Mutex<()>>,
}

impl SyncCoordinator {
    pub fn new(
        accounts: SyncAccountService,
        granular: SyncGranularRepository,
        database: LibraryDatabase,
    ) -> Self {
        Self {
            accounts,
            granular,
            database,
            sync_lock: Arc::new(Mutex::new(())),
        }
    }

    pub async fn synchronize(&self, session: &SyncSession) -> Result<SyncReport> {
        let _sync_guard = self.sync_lock.lock().await;
        let server_url = session.server_url.clone();
        let user_id = session.user_id.clone();

        let checkpoint = self
            .database
            .load_sync_checkpoint(server_url.clone(), user_id.clone())
            .await?
            .unwrap_or_default();
        let saved_document = self
            .database
            .load_sync_document(server_url.clone(), user_id.clone())
            .await?;
        let has_saved_document = saved_document.is_some();
        let mut document = saved_document.unwrap_or_default();
        let meta = self.accounts.vault_meta(session).await?;
        let mut remote_version = if meta.exists { checkpoint.vault_version } else { None };
        if meta.exists {
            match self
                .accounts
                .download_vault_snapshot(session, checkpoint.vault_version)
                .await?
            {
                SyncSnapshotDownload::NotModified => {
                    if !has_saved_document {
                        return Err(KonError::InvalidEncryptedData(
                            "sync server reports the vault is unchanged, but the local encrypted snapshot is missing; refusing to overwrite it"
                                .into(),
                        ));
                    }
                    remote_version = meta.version.or(remote_version);
                }
                SyncSnapshotDownload::NotFound => {
                    return Err(KonError::InvalidEncryptedData(
                        "sync server reports a vault but returned no snapshot".into(),
                    ));
                }
                SyncSnapshotDownload::Snapshot { version, document: remote_document } => {
                    document = merge_snapshots(
                        &remote_document,
                        &document,
                        checkpoint.last_local_push_timestamp,
                    );
                    remote_version = Some(version);
                }
            }
        }

        let tombstones = self
            .database
            .load_tombstones()
            .await?
            .into_iter()
            .map(to_sync_tombstone)
            .collect::<Vec<_>>();

        let granular_result = self
            .granular
            .sync(
                session,
                &document,
                checkpoint.items_since_timestamp,
                checkpoint.last_local_push_timestamp,
                &checkpoint.known_bookmark_ids,
                &tombstones,
            )
            .await?;
        document = granular_result.document;

        let mut upload_result = None;
        for attempt in 0..MAX_SNAPSHOT_CONFLICT_RETRIES {
            match self
                .accounts
                .upload_vault_snapshot(session, &document, remote_version)
                .await
            {
                Ok(response) => {
                    upload_result = Some(response);
                    break;
                }
                Err(KonError::SyncServer { status: 412, .. })
                    if attempt + 1 < MAX_SNAPSHOT_CONFLICT_RETRIES =>
                {
                    match self.accounts.download_vault_snapshot(session, None).await? {
                        SyncSnapshotDownload::Snapshot { version, document: latest_remote } => {
                            document = merge_snapshots(
                                &latest_remote,
                                &document,
                                checkpoint.last_local_push_timestamp,
                            );
                            remote_version = Some(version);
                        }
                        SyncSnapshotDownload::NotFound => {
                            document = merge_snapshots(
                                &VaultSnapshotDocument::default(),
                                &document,
                                checkpoint.last_local_push_timestamp,
                            );
                            remote_version = None;
                        }
                        SyncSnapshotDownload::NotModified => {
                            return Err(KonError::InvalidEncryptedData(
                                "unconditional conflict recovery unexpectedly returned not-modified"
                                    .into(),
                            ));
                        }
                    }
                }
                Err(error) => return Err(error),
            }
        }

        let uploaded = upload_result.ok_or_else(|| {
            KonError::InvalidConfiguration(
                "snapshot sync could not complete after repeated version conflicts".into(),
            )
        })?;
        let completed_at = now_millis()?;
        let next_checkpoint = SyncCheckpoint {
            vault_version: Some(uploaded.version),
            items_since_timestamp: granular_result.server_timestamp,
            last_local_push_timestamp: granular_result.last_local_push_timestamp,
            last_sync_timestamp: completed_at,
            known_bookmark_ids: granular_result.known_bookmark_ids.clone(),
        };

        self.database
            .persist_sync_result(
                server_url,
                user_id,
                next_checkpoint,
                document,
                granular_result.opaque_items.clone(),
                granular_result.acknowledged_tombstones.iter().cloned().collect(),
            )
            .await?;

        Ok(SyncReport {
            vault_version: Some(uploaded.version),
            items_pulled: granular_result.items_pulled,
            items_pushed: granular_result.items_pushed,
            opaque_items_preserved: granular_result.opaque_items.len(),
            tombstones_acknowledged: granular_result.acknowledged_tombstones.len(),
            completed_at,
        })
    }
}

fn to_sync_tombstone(item: StoredSyncTombstone) -> SyncTombstone {
    SyncTombstone {
        id: item.record_id,
        deleted_at: item.deleted_at,
        payload: item.payload,
    }
}

fn now_millis() -> Result<i64> {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|duration| duration.as_millis().min(i64::MAX as u128) as i64)
        .map_err(|error| KonError::InvalidConfiguration(error.to_string()))
}
