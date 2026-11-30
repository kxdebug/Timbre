package voice.features.settings.player

data class PlayerSettingsViewState(
  val onlinePreloadEnabled: Boolean,
  val onlinePreloadTriggerPercent: Int,
  val onlinePreloadChapterCount: Int,
  val onlinePreloadIntervalSeconds: Int,
  val onlinePreloadMaxCacheMb: Int,
  val onlinePreloadCacheLimitEnabled: Boolean,
  val onlinePreloadUsedBytes: Long,
  val onlinePreloadWifiOnly: Boolean,
  val seekTimeInSeconds: Int,
  val autoRewindInSeconds: Int,
  val btSkipToChapter: Boolean,
  val notificationChapterButtons: Boolean,
  val autoRefreshWifi: Boolean,
  val dialog: Dialog?,
) {
  enum class Dialog {
    OnlinePreloadTrigger,
    OnlinePreloadCount,
    OnlinePreloadInterval,
    OnlinePreloadMaxCache,
    SeekTime,
    AutoRewindAmount,
  }
}
