import java.io.OutputStream;
import java.net.URI;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Runs Scaladoc 3 with javalib classes shadowing the ones of the JDK, see
 * https://github.com/scala/scala3/issues/16709. Started by `Compile / doc` of
 * javalib as a single-file program, in a JVM of its own.
 *
 * Arguments: javalib classes directory, path of a temporary jar, Scaladoc options
 */
public class JavalibScaladoc {
  public static void main(String[] args) throws Exception {
    Path classes = Paths.get(args[0]);
    Path jdkJar = Paths.get(args[1]);
    packJavaBase(jdkJar);

    // Before Scala 3.8 the compiler reads the JDK from sun.boot.class.path when
    // it runs on Java 8. The JVM ignores -Djava.specification.version.
    System.setProperty("java.specification.version", "1.8");
    System.setProperty("sun.boot.class.path", classes + java.io.File.pathSeparator + jdkJar);

    List<String> scaladocArgs = new ArrayList<>(Arrays.asList(args).subList(2, args.length));
    try (Stream<Path> files = Files.walk(classes)) {
      files.map(Path::toString).filter(p -> p.endsWith(".tasty")).sorted().forEach(scaladocArgs::add);
    }
    // sbt logs stderr as errors, including Scaladoc warnings and notices
    System.setErr(System.out);
    dotty.tools.scaladoc.Main.main(scaladocArgs.toArray(new String[0]));
  }

  // Types like java.lang.Object are not defined by javalib
  private static void packJavaBase(Path jar) throws Exception {
    Path root = FileSystems.getFileSystem(URI.create("jrt:/")).getPath("/modules/java.base");
    try (OutputStream out = Files.newOutputStream(jar);
        ZipOutputStream zip = new ZipOutputStream(out);
        Stream<Path> files = Files.walk(root)) {
      zip.setLevel(0);
      for (Path file : (Iterable<Path>) files::iterator) {
        String name = root.relativize(file).toString();
        if (name.endsWith(".class") && !name.equals("module-info.class")) {
          zip.putNextEntry(new ZipEntry(name));
          Files.copy(file, zip);
          zip.closeEntry();
        }
      }
    }
  }
}
