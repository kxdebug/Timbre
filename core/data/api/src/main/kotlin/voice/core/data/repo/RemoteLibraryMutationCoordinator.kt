package voice.core.data.repo

/** Runs local writes after pending remote identity migrations finish, under their shared gate. */
public interface RemoteLibraryMutationCoordinator {
  public suspend fun <T> withStableLibrary(block: suspend () -> T): T
}
