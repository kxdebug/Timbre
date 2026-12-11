package voice.app;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.provider.DocumentsContract.Root;
import android.provider.DocumentsProvider;
import java.io.FileNotFoundException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

public class BookshelfValidationDocumentsProvider extends DocumentsProvider {
  private static final String VALIDATION_PACKAGE = "app.timbre.audiobook.validation";

  private static final class Case {
    final String root;
    final CountDownLatch entered = new CountDownLatch(1);
    final CountDownLatch release;
    final AtomicInteger metadata = new AtomicInteger();
    final AtomicInteger deletes = new AtomicInteger();
    final AtomicBoolean deleted = new AtomicBoolean();
    final AtomicBoolean gateExpired = new AtomicBoolean();
    final AtomicLong enteredAt = new AtomicLong();
    final AtomicInteger callerUid = new AtomicInteger(-1);
    volatile String thread = "";

    Case(String root, boolean slow) {
      this.root = root;
      release = new CountDownLatch(slow ? 1 : 0);
    }
  }

  private final ConcurrentHashMap<String, Case> cases = new ConcurrentHashMap<>();

  @Override
  public boolean onCreate() {
    return true;
  }

  @Override
  public Bundle call(String method, String arg, Bundle extras) {
    if (!"configure".equals(method) && !"grant".equals(method) && !"status".equals(method)
        && !"awaitDelete".equals(method) && !"release".equals(method)
        && !"revoke".equals(method) && !"cleanup".equals(method)) {
      return super.call(method, arg, extras);
    }
    if (Binder.getCallingUid() != Process.myUid()) {
      throw new IllegalStateException("Fixture management is restricted to its own APK UID");
    }
    if (extras == null) throw new IllegalArgumentException("Missing fixture arguments");
    if (!VALIDATION_PACKAGE.equals(extras.getString("package"))) {
      throw new IllegalArgumentException("Unexpected validation target");
    }
    String root = extras.getString("rootId");
    if (root == null || !root.startsWith("BSH06-")
        || !UUID.fromString(root.substring(6)).toString().equals(root.substring(6))) {
      throw new IllegalArgumentException("Invalid isolated document root");
    }
    if ("configure".equals(method)
        && cases.putIfAbsent(root, new Case(root, extras.getBoolean("slow"))) != null) {
      throw new IllegalStateException("Isolated document case already configured");
    }
    Case fixture = cases.get(root);
    if (fixture == null) throw new IllegalArgumentException("Unknown isolated document case");
    switch (method) {
      case "grant":
      case "revoke":
        Context context = getContext();
        if (context == null) throw new IllegalStateException("Provider has no context");
        ProviderInfo info;
        try {
          info = context.getPackageManager().getProviderInfo(new ComponentName(context, getClass()), 0);
        } catch (PackageManager.NameNotFoundException error) {
          throw new IllegalStateException("Fixture provider is not registered", error);
        }
        Uri tree = DocumentsContract.buildTreeDocumentUri(info.authority, root);
        long identity = Binder.clearCallingIdentity();
        try {
          int readWrite = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
          if ("grant".equals(method)) {
            context.grantUriPermission(VALIDATION_PACKAGE, tree,
                readWrite | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
          } else {
            context.revokeUriPermission(VALIDATION_PACKAGE, tree, readWrite);
          }
        } finally {
          Binder.restoreCallingIdentity(identity);
        }
        break;
      case "awaitDelete":
        if (!await(fixture.entered, 4)) throw new IllegalStateException("Actual delete never reached the provider");
        break;
      case "release":
        fixture.release.countDown();
        break;
      case "cleanup":
        fixture.release.countDown();
        cases.remove(root);
        break;
      default:
        break;
    }
    Bundle result = new Bundle();
    result.putInt("metadataQueries", fixture.metadata.get());
    result.putInt("deletes", fixture.deletes.get());
    result.putBoolean("entered", fixture.entered.getCount() == 0L);
    result.putBoolean("deleted", fixture.deleted.get());
    result.putBoolean("gateExpired", fixture.gateExpired.get());
    result.putLong("enteredAtNanos", fixture.enteredAt.get());
    result.putInt("deleteCallerUid", fixture.callerUid.get());
    result.putString("deleteThread", fixture.thread);
    return result;
  }

  @Override
  public Cursor queryRoots(String[] projection) {
    String[] columns = projection == null
        ? new String[] {Root.COLUMN_ROOT_ID, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_TITLE, Root.COLUMN_FLAGS}
        : projection;
    MatrixCursor result = new MatrixCursor(columns);
    for (Case fixture : cases.values()) {
      Map<String, Object> values = new HashMap<>();
      values.put(Root.COLUMN_ROOT_ID, fixture.root);
      values.put(Root.COLUMN_DOCUMENT_ID, fixture.root);
      values.put(Root.COLUMN_TITLE, "Bookshelf deletion validation");
      values.put(Root.COLUMN_FLAGS, Root.FLAG_SUPPORTS_IS_CHILD);
      addRow(result, columns, values);
    }
    return result;
  }

  @Override
  public Cursor queryDocument(String documentId, String[] projection) throws FileNotFoundException {
    Case fixture = find(documentId);
    fixture.metadata.incrementAndGet();
    return documents(fixture, new String[] {documentId}, projection);
  }

  @Override
  public Cursor queryChildDocuments(String parentDocumentId, String[] projection, String sortOrder)
      throws FileNotFoundException {
    Case fixture = find(parentDocumentId);
    String[] ids;
    if (fixture.root.equals(parentDocumentId)) {
      ids = new String[] {fixture.root + "/book"};
    } else if ((fixture.root + "/book").equals(parentDocumentId)) {
      ids = new String[] {fixture.root + "/book/1.mp3"};
    } else {
      ids = new String[0];
    }
    return documents(fixture, ids, projection);
  }

  @Override
  public boolean isChildDocument(String parentDocumentId, String documentId) {
    return documentId.startsWith(parentDocumentId + "/") && cases.containsKey(rootOf(parentDocumentId));
  }

  @Override
  public void deleteDocument(String documentId) throws FileNotFoundException {
    Case fixture = find(documentId);
    if (!(fixture.root + "/book").equals(documentId)) throw new IllegalArgumentException("Unexpected delete document");
    if (fixture.deleted.get()) throw new IllegalStateException("Document already deleted");
    fixture.deletes.incrementAndGet();
    fixture.callerUid.set(Binder.getCallingUid());
    fixture.thread = Thread.currentThread().getName();
    fixture.enteredAt.set(SystemClock.elapsedRealtimeNanos());
    fixture.entered.countDown();
    if (!await(fixture.release, 3)) {
      fixture.gateExpired.set(true);
      throw new FileNotFoundException("Finite BSH06 gate expired");
    }
    fixture.deleted.set(true);
  }

  @Override
  public ParcelFileDescriptor openDocument(String documentId, String mode, CancellationSignal signal)
      throws FileNotFoundException {
    throw new FileNotFoundException("Only synthetic metadata and deletion are supported");
  }

  private Case find(String id) throws FileNotFoundException {
    Case fixture = cases.get(rootOf(id));
    if (fixture == null) throw new FileNotFoundException(id);
    return fixture;
  }

  private static String rootOf(String id) {
    int slash = id.indexOf('/');
    return slash < 0 ? id : id.substring(0, slash);
  }

  private Cursor documents(Case fixture, String[] ids, String[] projection) {
    String[] columns = projection == null
        ? new String[] {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS}
        : projection;
    MatrixCursor result = new MatrixCursor(columns);
    for (String id : ids) {
      if (!id.equals(fixture.root) && fixture.deleted.get()) continue;
      if (!id.equals(fixture.root) && !id.equals(fixture.root + "/book")
          && !id.equals(fixture.root + "/book/1.mp3")) {
        throw new IllegalArgumentException("Unexpected fixture document");
      }
      boolean file = id.endsWith(".mp3");
      Map<String, Object> values = new HashMap<>();
      values.put(Document.COLUMN_DOCUMENT_ID, id);
      values.put(Document.COLUMN_DISPLAY_NAME, file ? "1.mp3" : "Controlled audiobook");
      values.put(Document.COLUMN_MIME_TYPE, file ? "audio/mpeg" : Document.MIME_TYPE_DIR);
      values.put(Document.COLUMN_SIZE, file ? 128L : 0L);
      values.put(Document.COLUMN_LAST_MODIFIED, 0L);
      values.put(Document.COLUMN_FLAGS, id.equals(fixture.root + "/book") ? Document.FLAG_SUPPORTS_DELETE : 0);
      addRow(result, columns, values);
    }
    return result;
  }

  private static void addRow(MatrixCursor cursor, String[] columns, Map<String, Object> values) {
    Object[] row = new Object[columns.length];
    for (int index = 0; index < columns.length; index++) row[index] = values.get(columns[index]);
    cursor.addRow(row);
  }

  private static boolean await(CountDownLatch latch, long seconds) {
    try {
      return latch.await(seconds, TimeUnit.SECONDS);
    } catch (InterruptedException error) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("Interrupted while waiting for the fixture gate", error);
    }
  }
}
