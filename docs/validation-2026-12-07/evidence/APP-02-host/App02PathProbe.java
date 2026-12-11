import java.io.File;

class App02PathProbe {
  public static void main(String[] args) {
    var parent = new File("");
    System.out.println("user.dir=" + System.getProperty("user.dir"));
    System.out.println("emptyParent=" + parent.getAbsolutePath());
    System.out.println("rootBuildTarget=" + new File(parent, "build.gradle.kts").getAbsolutePath());
    System.out.println("nestedBuildTarget=" + new File(new File("features/settings"), "build.gradle.kts").getAbsolutePath());
  }
}
