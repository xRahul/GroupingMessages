package in.rahulja.groupingmessages;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.Before;
import org.junit.Test;

public class ArchitectureBoundaryTest {

  private Path mainJava;

  @Before
  public void locateMainSources() {
    Path candidate = Paths.get("src", "main", "java");
    if (!Files.isDirectory(candidate)) {
      candidate = Paths.get("app", "src", "main", "java");
    }
    assertTrue("main sources directory must exist: " + candidate, Files.isDirectory(candidate));
    mainJava = candidate;
  }

  private static List<Path> javaFiles(Path root) throws IOException {
    try (Stream<Path> stream = Files.walk(root)) {
      return stream.filter(p -> p.toString().endsWith(".java")).sorted().toList();
    }
  }

  private static String read(Path path) throws IOException {
    return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
  }

  @Test
  public void noExecutorsOrThreadsOutsideAppExecutors() throws IOException {
    Pattern pattern = Pattern.compile("(?<![A-Za-z])Executors\\.|new Thread\\(");
    for (Path file : javaFiles(mainJava)) {
      if (file.endsWith(Paths.get("vm", "AppExecutors.java"))) {
        continue;
      }
      String text = read(file);
      assertFalse(
          "executor/thread creation outside AppExecutors: " + file, pattern.matcher(text).find());
    }
  }

  @Test
  public void viewModelsAndReviewCoordinatorDoNotReferenceDaos() throws IOException {
    Path vm = mainJava.resolve(Paths.get("in", "rahulja", "groupingmessages", "vm"));
    List<Path> files = new ArrayList<>(javaFiles(vm));
    Path coordinator =
        mainJava.resolve(
            Paths.get("in", "rahulja", "groupingmessages", "ui", "SmsReviewCoordinator.java"));
    assertTrue("SmsReviewCoordinator must exist", Files.exists(coordinator));
    files.add(coordinator);
    Pattern pattern = Pattern.compile("\\b(SmsDao|CategoryDao)\\.");
    for (Path file : files) {
      if (!file.getFileName().toString().endsWith("ViewModel.java") && !file.equals(coordinator)) {
        continue;
      }
      assertFalse("DAO reference in " + file, pattern.matcher(read(file)).find());
    }
  }

  @Test
  public void repositoriesDoNotCacheDatabaseHandle() throws IOException {
    Path repoDir =
        mainJava.resolve(Paths.get("in", "rahulja", "groupingmessages", "data", "repository"));
    Path backupRepo =
        mainJava.resolve(
            Paths.get(
                "in", "rahulja", "groupingmessages", "data", "backup", "BackupRepository.java"));
    List<Path> files = new ArrayList<>(javaFiles(repoDir));
    files.add(backupRepo);
    Pattern fieldPattern = Pattern.compile("\\bSQLiteDatabase\\s+\\w+\\s*[;=]");
    for (Path file : files) {
      assertTrue("repository file should exist: " + file, Files.exists(file));
      String text = read(file);
      assertFalse("cached SQLiteDatabase field in " + file, fieldPattern.matcher(text).find());
    }
  }

  @Test
  public void providerGatewayHasNoWriteOrDeleteCalls() throws IOException {
    Path providerDir =
        mainJava.resolve(Paths.get("in", "rahulja", "groupingmessages", "data", "provider"));
    Pattern pattern = Pattern.compile("\\.(insert|delete)\\(");
    for (Path file : javaFiles(providerDir)) {
      assertFalse("provider write/delete in " + file, pattern.matcher(read(file)).find());
    }
  }

  @Test
  public void smsDaoHasNoRawSqlStatementsAndUniqueFragments() throws IOException {
    Path dbDir = mainJava.resolve(Paths.get("in", "rahulja", "groupingmessages", "data", "db"));
    Pattern literalPattern = Pattern.compile("\"((?:[^\"\\\\]|\\\\.)*)\"");
    Pattern rawSql =
        Pattern.compile(
            "(?is)^\\s*(SELECT\\b.*\\bFROM\\b|INSERT\\s+INTO\\b|UPDATE\\s+\\w+\\s+SET\\b|DELETE\\s+FROM\\b|PRAGMA\\s+\\w+)");
    Pattern conditionalFragment =
        Pattern.compile("(?i)\\b(WHERE|ORDER\\s+BY|LIMIT|ASC|DESC|AND|OR)\\b");
    Map<String, Integer> counts = new HashMap<>();
    try (Stream<Path> stream = Files.list(dbDir)) {
      List<Path> files =
          stream.filter(p -> p.getFileName().toString().startsWith("SmsDao")).sorted().toList();
      assertFalse("SmsDao files must exist", files.isEmpty());
      for (Path file : files) {
        Matcher matcher = literalPattern.matcher(read(file));
        while (matcher.find()) {
          String literal = matcher.group(1).trim();
          assertFalse(
              "raw SQL statement literal in " + file + ": " + literal,
              rawSql.matcher(literal).find());
          boolean parameterizedFragment = literal.length() >= 6 && literal.contains("?");
          boolean conditional =
              literal.length() >= 8 && conditionalFragment.matcher(literal).find();
          if (parameterizedFragment || conditional) {
            counts.merge(literal, 1, Integer::sum);
          }
        }
      }
    }
    assertFalse("expected query-builder fragments to guard", counts.isEmpty());
    for (Map.Entry<String, Integer> entry : counts.entrySet()) {
      assertTrue(
          "duplicated SQL fragment literal: " + entry.getKey() + " x" + entry.getValue(),
          entry.getValue() == 1);
    }
  }

  @Test
  public void diskExecutorIsSingleThreaded() throws IOException {
    Path appExecutors =
        mainJava.resolve(Paths.get("in", "rahulja", "groupingmessages", "vm", "AppExecutors.java"));
    String text = read(appExecutors);
    assertTrue(
        "DISK_IO must use Executors.newSingleThreadExecutor",
        Pattern.compile("DISK_IO[^;]*Executors\\.newSingleThreadExecutor", Pattern.DOTALL)
            .matcher(text)
            .find());
  }
}
