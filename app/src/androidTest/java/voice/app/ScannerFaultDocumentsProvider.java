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
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.provider.DocumentsContract.Root;
import android.provider.DocumentsProvider;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

public class ScannerFaultDocumentsProvider extends DocumentsProvider {
  private static final String VALIDATION_PACKAGE = "app.timbre.audiobook.validation";
  private String failMetadata;
  private String failChildren;
  private boolean flat;
  private boolean ordering;
  private int metadataQueries;
  private int childQueries;
  private int aChildQueries;
  private int bChildQueries;
  private int openQueries;
  private int injectedFailures;

  @Override
  public boolean onCreate() {
    return true;
  }

  @Override
  public Bundle call(String method, String arg, Bundle extras) {
    switch (method) {
      case "configure":
        failMetadata = extras == null ? null : extras.getString("failMetadata");
        failChildren = extras == null ? null : extras.getString("failChildren");
        flat = extras != null && extras.getBoolean("flat");
        ordering = extras != null && extras.getBoolean("ordering");
        metadataQueries = 0;
        childQueries = 0;
        aChildQueries = 0;
        bChildQueries = 0;
        openQueries = 0;
        injectedFailures = 0;
        break;
      case "grant":
      case "revoke":
        String targetPackage = extras == null ? null : extras.getString("package");
        if (targetPackage == null) throw new IllegalArgumentException("Missing target package");
        if (!VALIDATION_PACKAGE.equals(targetPackage)) throw new IllegalStateException("Unexpected validation target");
        Context context = getContext();
        if (context == null) throw new IllegalStateException("Provider has no context");
        ProviderInfo info;
        try {
          info = context.getPackageManager().getProviderInfo(new ComponentName(context, getClass()), 0);
        } catch (PackageManager.NameNotFoundException error) {
          throw new IllegalStateException("Fixture provider is not registered", error);
        }
        String treeId = extras == null ? null : extras.getString("treeId");
        if (treeId == null) treeId = "root";
        if (!"root".equals(treeId) && !"900".equals(treeId) && !"100".equals(treeId)) {
          throw new IllegalArgumentException("Unsupported fixture tree");
        }
        Uri treeUri = DocumentsContract.buildTreeDocumentUri(info.authority, treeId);
        long identity = Binder.clearCallingIdentity();
        try {
          if ("grant".equals(method)) {
            context.grantUriPermission(targetPackage, treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
          } else {
            context.revokeUriPermission(targetPackage, treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
          }
        } finally {
          Binder.restoreCallingIdentity(identity);
        }
        break;
      case "status":
        break;
      default:
        return super.call(method, arg, extras);
    }
    Bundle result = new Bundle();
    result.putInt("metadataQueries", metadataQueries);
    result.putInt("childQueries", childQueries);
    result.putInt("aChildQueries", aChildQueries);
    result.putInt("bChildQueries", bChildQueries);
    result.putStringArray("supportedTreeIds", new String[] {"root", "900", "100"});
    result.putInt("openQueries", openQueries);
    result.putInt("injectedFailures", injectedFailures);
    return result;
  }

  @Override
  public Cursor queryRoots(String[] projection) {
    String[] columns = projection == null
        ? new String[] {Root.COLUMN_ROOT_ID, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_TITLE, Root.COLUMN_FLAGS}
        : projection;
    Map<String, Object> values = new HashMap<>();
    values.put(Root.COLUMN_ROOT_ID, "scanner-regression");
    values.put(Root.COLUMN_DOCUMENT_ID, "root");
    values.put(Root.COLUMN_TITLE, "Scanner regression fixture");
    values.put(Root.COLUMN_FLAGS, Root.FLAG_SUPPORTS_IS_CHILD);
    MatrixCursor result = new MatrixCursor(columns);
    addRow(result, columns, values);
    return result;
  }

  @Override
  public Cursor queryDocument(String documentId, String[] projection) throws FileNotFoundException {
    metadataQueries++;
    if (documentId.equals(failMetadata)) {
      injectedFailures++;
      throw new FileNotFoundException("injected metadata failure for " + documentId);
    }
    return documents(new String[] {documentId}, projection);
  }

  @Override
  public Cursor queryChildDocuments(String parentDocumentId, String[] projection, String sortOrder)
      throws FileNotFoundException {
    childQueries++;
    if ("900".equals(parentDocumentId)) aChildQueries++;
    if ("100".equals(parentDocumentId)) bChildQueries++;
    if (parentDocumentId.equals(failChildren)) {
      injectedFailures++;
      throw new FileNotFoundException("injected child enumeration failure for " + parentDocumentId);
    }
    String[] ids;
    switch (parentDocumentId) {
      case "root":
        ids = flat
            ? (ordering ? new String[] {"10", "99"} : new String[] {"99", "10"})
            : (ordering ? new String[] {"100", "900"} : new String[] {"900", "100"});
        break;
      case "900":
        ids = new String[] {"99"};
        break;
      case "100":
        ids = new String[] {"10"};
        break;
      default:
        ids = new String[0];
    }
    return documents(ids, projection);
  }

  @Override
  public boolean isChildDocument(String parentDocumentId, String documentId) {
    switch (parentDocumentId) {
      case "root":
        return "900".equals(documentId) || "100".equals(documentId)
            || "99".equals(documentId) || "10".equals(documentId);
      case "900":
        return "99".equals(documentId);
      case "100":
        return "10".equals(documentId);
      default:
        return false;
    }
  }

  @Override
  public ParcelFileDescriptor openDocument(String documentId, String mode, CancellationSignal signal)
      throws FileNotFoundException {
    if (!"r".equals(mode)) throw new IllegalStateException("Only read mode is supported");
    if (!"99".equals(documentId) && !"10".equals(documentId)) throw new FileNotFoundException(documentId);
    openQueries++;
    Context context = getContext();
    if (context == null) throw new IllegalStateException("Provider has no context");
    File file = new File(context.getCacheDir(), "scanner-fixture-" + documentId + ".wav");
    try {
      if (!context.getCacheDir().getCanonicalFile().equals(file.getCanonicalFile().getParentFile())) {
        throw new IllegalStateException("Fixture WAV escaped the cache directory");
      }
      if (!file.exists()) {
        try (FileOutputStream output = new FileOutputStream(file)) {
          output.write(wav());
        }
      }
    } catch (IOException error) {
      FileNotFoundException failure = new FileNotFoundException(error.getMessage());
      failure.initCause(error);
      throw failure;
    }
    return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
  }

  private Cursor documents(String[] ids, String[] projection) throws FileNotFoundException {
    String[] columns = projection == null
        ? new String[] {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_MIME_TYPE, Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS}
        : projection;
    MatrixCursor result = new MatrixCursor(columns);
    for (String id : ids) {
      boolean directory = "root".equals(id) || "900".equals(id) || "100".equals(id);
      String name;
      switch (id) {
        case "root": name = "Book"; break;
        case "900": name = "CD 1"; break;
        case "100": name = "CD 2"; break;
        case "99": name = ordering && !flat ? "Chapter 9.wav" : "Chapter 1.wav"; break;
        case "10": name = ordering && !flat ? "Chapter 1.wav" : "Chapter 2.wav"; break;
        default: throw new FileNotFoundException(id);
      }
      Map<String, Object> values = new HashMap<>();
      values.put(Document.COLUMN_DOCUMENT_ID, id);
      values.put(Document.COLUMN_MIME_TYPE, directory ? Document.MIME_TYPE_DIR : "audio/wav");
      values.put(Document.COLUMN_DISPLAY_NAME, name);
      values.put(Document.COLUMN_SIZE, directory ? 0L : 16_044L);
      values.put(Document.COLUMN_LAST_MODIFIED, 1_000L);
      values.put(Document.COLUMN_FLAGS, 0);
      addRow(result, columns, values);
    }
    return result;
  }

  private static void addRow(MatrixCursor cursor, String[] columns, Map<String, Object> values) {
    Object[] row = new Object[columns.length];
    for (int index = 0; index < columns.length; index++) row[index] = values.get(columns[index]);
    cursor.addRow(row);
  }

  private byte[] wav() {
    ByteBuffer buffer = ByteBuffer.allocate(16_044).order(ByteOrder.LITTLE_ENDIAN);
    buffer.put("RIFF".getBytes(StandardCharsets.US_ASCII));
    buffer.putInt(16_036);
    buffer.put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII));
    buffer.putInt(16);
    buffer.putShort((short) 1);
    buffer.putShort((short) 1);
    buffer.putInt(8_000);
    buffer.putInt(16_000);
    buffer.putShort((short) 2);
    buffer.putShort((short) 16);
    buffer.put("data".getBytes(StandardCharsets.US_ASCII));
    buffer.putInt(16_000);
    return buffer.array();
  }
}
