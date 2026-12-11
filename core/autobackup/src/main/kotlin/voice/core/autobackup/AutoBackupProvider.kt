package voice.core.autobackup

import voice.core.webdav.WebDavAutoBackupRunner

/** Root-graph access needed by WorkManager workers, whose constructors are framework-owned. */
public interface AutoBackupProvider {
  public val webDavAutoBackupRunner: WebDavAutoBackupRunner
}
