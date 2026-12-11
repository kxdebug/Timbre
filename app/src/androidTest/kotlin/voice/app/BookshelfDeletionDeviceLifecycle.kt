package voice.app

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

internal class BookshelfDeletionDeviceLifecycle(
  private val joinTimeoutMs: Long = 10_000,
  private val record: (Report) -> Unit = {},
) {
  enum class State { Open, Stopping, Released, RetainedUnsafe, ReleaseFailed }

  data class Report(
    val state: State,
    val jobs: Map<String, String>,
    val paths: Map<String, String>,
    val unknownOwners: List<String>,
    val checks: Map<String, String>,
    val releases: Map<String, String>,
    val errors: List<String>,
  ) {
    fun details(): Map<String, String> = mapOf(
      "lifecycleState" to state.name,
      "jobs" to jobs.entries.joinToString("\n") { "${it.key}: ${it.value}" },
      "paths" to paths.entries.joinToString("\n") { "${it.key}: ${it.value}" },
      "unknownOwners" to unknownOwners.joinToString("\n"),
      "checks" to checks.entries.joinToString("\n") { "${it.key}: ${it.value}" },
      "releases" to releases.entries.joinToString("\n") { "${it.key}: ${it.value}" },
      "errors" to errors.joinToString("\n"),
      "shelfCleanup" to "Retained: ShelfCollectionsStore has no public close handle",
      "controlReplyBoundary" to "Unverified: configure/grant may apply before a lost reply",
    )
  }

  var state: State = State.Open
    private set
  private val jobs = linkedMapOf<String, Job>()
  private val paths = linkedMapOf<String, String>()
  private val unknownOwners = linkedSetOf<String>()
  private val stopActions = linkedMapOf<String, suspend () -> Unit>()
  private val checks = linkedMapOf<String, suspend () -> Unit>()
  private val checkResults = linkedMapOf<String, String>()
  private val releases = linkedMapOf<String, suspend () -> Unit>()
  private val releaseResults = linkedMapOf<String, String>()
  private val errors = mutableListOf<Throwable>()
  private var failure: Throwable? = null

  init {
    require(joinTimeoutMs > 0)
  }

  fun requireOpen() {
    check(state == State.Open) { "Deletion fixture is $state" }
  }

  fun ownJob(
    name: String,
    job: Job,
  ) {
    requireOpen()
    check(name !in jobs)
    jobs[name] = job
  }

  fun ownScope(
    name: String,
    instance: Any,
    fieldName: String = "scope",
  ): Job = construct(name) {
    val scope = instance.javaClass.getDeclaredField(fieldName).run {
      isAccessible = true
      get(instance) as CoroutineScope
    }
    val job = checkNotNull(scope.coroutineContext[Job])
    ownJob(name, job)
    job
  }

  fun <T> construct(
    name: String,
    create: () -> T,
  ): T {
    requireOpen()
    return try {
      create()
    } catch (error: Throwable) {
      unknownOwners.add(name)
      throw error
    }
  }

  fun retainPath(
    name: String,
    path: String,
  ) {
    requireOpen()
    check(name !in paths)
    paths[name] = path
  }

  fun onStop(
    name: String,
    action: suspend () -> Unit,
  ) {
    requireOpen()
    check(name !in stopActions)
    stopActions[name] = action
  }

  fun checkBeforeRelease(
    name: String,
    action: suspend () -> Unit,
  ) {
    requireOpen()
    check(name !in checks)
    checks[name] = action
    checkResults[name] = "NOT_CHECKED"
  }

  fun releaseAfterStop(
    name: String,
    action: suspend () -> Unit,
  ) {
    requireOpen()
    check(name !in releases)
    releases[name] = action
    releaseResults[name] = "NOT_ATTEMPTED"
  }

  suspend fun close(bodyFailure: Throwable? = null): Unit = withContext(NonCancellable) {
    if (state != State.Open) {
      check(state != State.Stopping) { "Concurrent deletion-fixture close" }
      failure?.let { throw it }
      return@withContext
    }
    state = State.Stopping
    bodyFailure?.let(::remember)
    var stopFailed = false
    for (job in jobs.values.distinct()) {
      try {
        job.cancel()
      } catch (error: Throwable) {
        stopFailed = true
        remember(error)
      }
    }
    for (action in stopActions.values) {
      try {
        action()
      } catch (error: Throwable) {
        stopFailed = true
        remember(error)
      }
    }
    try {
      // These are already-owned external Jobs; do not launch cleanup children here.
      withTimeout(joinTimeoutMs) {
        jobs.values.distinct().forEach { it.join() }
      }
    } catch (error: Throwable) {
      stopFailed = true
      remember(error)
    }
    if (unknownOwners.isNotEmpty()) {
      stopFailed = true
      remember(IllegalStateException("Unknown construction owners: ${unknownOwners.joinToString()}"))
    }
    if (jobs.values.any { !it.isCompleted }) {
      stopFailed = true
      remember(IllegalStateException("Deletion-fixture users have not all stopped"))
    }
    if (!stopFailed) {
      for ((name, action) in checks) {
        try {
          action()
          checkResults[name] = "PASSED"
        } catch (error: Throwable) {
          checkResults[name] = "FAILED"
          stopFailed = true
          remember(error)
        }
      }
    }
    if (stopFailed) {
      state = State.RetainedUnsafe
    } else {
      var releaseFailed = false
      for ((name, action) in releases.entries.toList().asReversed()) {
        try {
          action()
          releaseResults[name] = "RELEASED"
        } catch (error: Throwable) {
          releaseResults[name] = "FAILED"
          releaseFailed = true
          remember(error)
        }
      }
      state = if (releaseFailed) State.ReleaseFailed else State.Released
    }
    try {
      record(snapshot())
    } catch (error: Throwable) {
      if (state == State.Released) state = State.ReleaseFailed
      remember(error)
    }
    failure?.let { throw it }
  }

  fun snapshot(): Report = Report(
    state = state,
    jobs = jobs.mapValues { (_, job) ->
      "active=${job.isActive},cancelled=${job.isCancelled},completed=${job.isCompleted}"
    },
    paths = paths.toMap(),
    unknownOwners = unknownOwners.toList(),
    checks = checkResults.toMap(),
    releases = releaseResults.toMap(),
    errors = errors.map { "${it.javaClass.name}: ${it.message}" },
  )

  private fun remember(error: Throwable) {
    if (errors.any { it === error }) return
    errors.add(error)
    val first = failure
    if (first == null) failure = error else first.addSuppressed(error)
  }
}
