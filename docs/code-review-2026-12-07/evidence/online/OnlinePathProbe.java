import java.io.File;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;

/** Synthetic-only reproduction of FileCache's encoding and File concatenation. */
class OnlinePathProbe {
  static String safe(String segment) throws Exception {
    String encoded = URLEncoder.encode(segment, StandardCharsets.UTF_8.name()).replace("+", "%20");
    if (encoded.length() <= 100) return encoded;
    byte[] digest = MessageDigest.getInstance("SHA-256").digest(segment.getBytes(StandardCharsets.UTF_8));
    StringBuilder out = new StringBuilder();
    for (byte b : digest) out.append(String.format("%02x", b));
    return out.toString();
  }

  // Equivalent bottom-up traversal, confined here to synthetic files only.
  static boolean deleteBottomUp(File file) {
    boolean result = true;
    File[] children = file.listFiles();
    if (children != null) for (File child : children) result = deleteBottomUp(child) && result;
    return (file.delete() || !file.exists()) && result;
  }

  static void runCase(File base, String name, String source, String book, boolean backupCase) throws Exception {
    File filesDir = new File(new File(base, name), "files");
    File root = new File(filesDir, "online_chapters");
    File sourceDir = new File(root, safe("jdr:demo"));
    if (!sourceDir.mkdirs()) throw new IllegalStateException("Probe directory already exists or could not be created");
    File sibling = backupCase
        ? new File(filesDir, "datastore/onlineBooks.synthetic-sentinel")
        : new File(root, "jdr%3Aother/book2/chapter.audio.synthetic-sentinel");
    Files.createDirectories(sibling.toPath().getParent());
    Files.writeString(sibling.toPath(), "synthetic content, no application data");
    File target = new File(new File(root, safe(source)), safe(book));
    File expected = backupCase ? filesDir : root;
    if (!target.getCanonicalFile().equals(expected.getCanonicalFile())) throw new IllegalStateException("Unexpected target");
    if (!expected.getCanonicalFile().toPath().startsWith(base.getCanonicalFile().toPath())) throw new IllegalStateException("Out of synthetic scope");
    System.out.println(name + " raw_target=" + target);
    System.out.println(name + " canonical_target=" + target.getCanonicalPath());
    System.out.println(name + " sentinel_before=" + sibling.exists());
    boolean result = deleteBottomUp(target);
    System.out.println(name + " deletion_return=" + result);
    System.out.println(name + " sentinel_after=" + sibling.exists());
    if (sibling.exists()) throw new IllegalStateException("Expected synthetic sentinel to be removed");
  }

  public static void main(String[] args) throws Exception {
    File base = new File(args[0]).getCanonicalFile();
    File workspace = new File(".").getCanonicalFile();
    File intended = new File(workspace, ".review-tmp/online-dot-segment-probe-20261207/data").getCanonicalFile();
    if (!base.equals(intended) || base.exists()) throw new IllegalStateException("Probe only permits a new exact synthetic data directory");
    System.out.println("safe(dotdot)=" + safe(".."));
    System.out.println("safe(dot)=" + safe("."));
    runCase(base, "extension_book_dotdot", "jdr:demo", "..", false);
    runCase(base, "restored_source_dotdot", "..", ".", true);
  }
}
