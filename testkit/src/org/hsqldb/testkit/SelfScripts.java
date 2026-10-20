/* Copyright (c) 2026, Holik Labs s.r.o.
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 *
 * Redistributions of source code must retain the above copyright notice, this
 * list of conditions and the following disclaimer.
 *
 * Redistributions in binary form must reproduce the above copyright notice,
 * this list of conditions and the following disclaimer in the documentation
 * and/or other materials provided with the distribution.
 *
 * Neither the name of Holik Labs s.r.o. nor the names of its contributors
 * may be used to endorse or promote products derived from this software
 * without specific prior written permission.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
 * AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
 * IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE
 * ARE DISCLAIMED. IN NO EVENT SHALL HOLIK LABS S.R.O. OR CONTRIBUTORS BE
 * LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR
 * CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF
 * SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS
 * INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN
 * CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE)
 * ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE
 * POSSIBILITY OF SUCH DAMAGE.
 */


package org.hsqldb.testkit;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.hsqldb.test.TestUtil;

/**
 * Runs the TestSelf*.txt scripts one after another against a single file
 * database, like org.hsqldb.test.TestUtil, and writes one line per failed
 * script to a report file. Problem details go to workDir/details.log.<p>
 *
 * With --roundtrip, each script is followed by a crash and recovery round
 * trip: the database is dumped with SCRIPT and closed with SHUTDOWN
 * IMMEDIATELY (no checkpoint, so the next open has to replay the log), then
 * a new JVM reopens it with hsqldb.full_log_replay=true and dumps it again.
 * Both dumps must contain the same lines and PERFORM CHECK ALL TABLE INDEX
 * must not report problems. Every step runs in its own JVM, because a crash
 * loses all in-memory state and HSQLDB keeps some state in static fields
 * (for example the system user that executes the log replay).<p>
 *
 * usage: SelfScripts scriptDir workDir reportFile [--roundtrip]
 *        [--props a=b;c=d] [--name variant]
 */
public final class SelfScripts {

    private static final String[] ERROR_MARKERS = {
        "returned an unexpected result", "could not be parsed",
        "Error encountered at command"
    };
    private static final int    MAX_DETAIL_LINES = 20;
    private static final long   STEP_TIMEOUT_MIN = 5;
    private static final int    EXIT_REPLAY_FAILED = 3;
    private static final String MODE_NORMAL        = "normal";
    private static final String MODE_RELAXED       = "relaxed";
    private static final String MODE_SCRIPT_ONLY   = "script-only";

    /**
     * Differences between the dump before the crash and after recovery that
     * do not mean lost or wrong data. Each rule rewrites both dumps before
     * they are compared; the differences it hides are still listed in
     * details.log as "normalized".
     */
    private static final Normalizer[] NORMALIZERS = {

        // the files timestamp of the last checkpoint; recovery checkpoints
        new Normalizer("checkpoint timestamp", "^SET FILES CHECK \\d+$",
                       "SET FILES CHECK #"),

        // generated specific names of routines get a new number on replay
        new Normalizer("generated SPECIFIC name",
                       "(SPECIFIC [A-Z0-9_\"]+?_)\\d+", "$1#"),

        // replayed default collation is written as a quoted identifier
        new Normalizer("quoted collation name",
                       "^(SET DATABASE COLLATION )\"([A-Z0-9_]+)\"", "$1$2"),

        // trigger and routine bodies are re-serialized on replay
        new Normalizer("routine body spacing",
                       "^CREATE (TRIGGER|FUNCTION|PROCEDURE) ", null),
    };

    private final File    scriptDir;
    private final File    workDir;
    private final File    rawResults;
    private final String  name;
    private final String  props;
    private final String  url;
    private final String  strictUrl;
    private final File    before;
    private final File    after;

    private SelfScripts(File scriptDir, File workDir, String props,
                        String name) {

        this.scriptDir  = scriptDir;
        this.workDir    = workDir;
        this.props      = props;
        this.name       = name;
        this.rawResults = new File(workDir, "results.raw");
        this.before     = new File(workDir, "before.sql");
        this.after      = new File(workDir, "after.sql");

        String dbPath = new File(workDir, "db/test").getAbsolutePath()
            .replace('\\', '/');

        url = "jdbc:hsqldb:file:" + dbPath + ";sql.enforce_strict_size=true"
              + (props.isEmpty() ? ""
                                 : ";" + props);
        strictUrl = url + ";hsqldb.full_log_replay=true";
    }

    public static void main(String[] args) throws Exception {

        File    scriptDir = new File(args[0]);
        File    workDir   = new File(args[1]).getAbsoluteFile();
        File    report    = new File(args[2]);
        boolean roundTrip = false;
        String  mode      = MODE_NORMAL;
        int     step      = -1;
        String  props     = "";
        String  name      = "";

        for (int i = 3; i < args.length; i++) {
            switch (args[i]) {

                case "--roundtrip" :
                    roundTrip = true;
                    break;

                case "--step" :
                    step = Integer.parseInt(args[++i]);
                    break;

                case "--mode" :
                    mode = args[++i];
                    break;

                case "--props" :
                    props = args[++i];
                    break;

                case "--name" :
                    name = args[++i];
                    break;

                default :
                    throw new IllegalArgumentException(args[i]);
            }
        }

        SelfScripts runner = new SelfScripts(scriptDir, workDir, props, name);
        int         exit   = 0;

        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        if (step >= 0) {
            exit = runner.runStep(step, mode);
        } else {
            runner.prepare();

            if (roundTrip) {
                runner.runRoundTrip();
            } else {
                runner.runAll();
            }

            runner.writeReport(report);
        }

        // the database may still be open with non-daemon timer threads
        System.exit(exit);
    }

    private void prepare() throws IOException {

        workDir.mkdirs();
        deleteRecursively(new File(workDir, "db").toPath());
        Files.deleteIfExists(rawResults.toPath());
        Files.deleteIfExists(before.toPath());
        Files.deleteIfExists(after.toPath());
        Files.deleteIfExists(new File(workDir, "details.log").toPath());
    }

    private File[] scripts() throws IOException {

        File[] files = scriptDir.listFiles(
            (dir, n) -> n.startsWith("TestSelf") && n.endsWith(".txt"));

        if (files == null || files.length == 0) {
            throw new IOException("no TestSelf scripts in " + scriptDir);
        }

        Arrays.sort(files, Comparator.comparing(File::getName));

        return files;
    }

    /** Plain mode: all scripts in this JVM, like TestUtil. */
    private void runAll() throws IOException {

        for (File file : scripts()) {
            record("script " + file.getName(), runScript(file));
        }
    }

    /**
     * Round trip driver: step k recovers the crash of step k - 1, verifies
     * it and then runs script k and crashes. The last step only recovers.
     */
    private void runRoundTrip() throws IOException, InterruptedException {

        File[] files = scripts();

        for (int k = 0; k <= files.length; k++) {
            int code = runChild(k, MODE_NORMAL);

            if (code == EXIT_REPLAY_FAILED) {

                // The failed replay can leave the JVM unusable, so one new
                // JVM opens the database without full log replay and checks
                // what was lost, and another one runs the next script.
                code = runChild(k, MODE_RELAXED);

                if (code == 0 && k < files.length) {
                    code = runChild(k, MODE_SCRIPT_ONLY);
                }
            }

            if (code != 0) {
                String id = k < files.length ? "script " + files[k].getName()
                                             : "roundtrip "
                                               + files[k - 1].getName();

                record(id, List.of("step " + k + " JVM exited with " + code));
            }
        }
    }

    private int runChild(int step,
                         String mode)
                         throws IOException, InterruptedException {

        List<String> command = new ArrayList<>();

        command.add(System.getProperty("java.home") + File.separator + "bin"
                    + File.separator + "java");

        // keeps -javaagent (coverage) and -D settings of this JVM
        command.addAll(
            ManagementFactory.getRuntimeMXBean().getInputArguments());
        command.add("-cp");
        command.add(System.getProperty("java.class.path"));
        command.add(SelfScripts.class.getName());
        command.add(scriptDir.getPath());
        command.add(workDir.getPath());
        command.add("-");
        command.add("--step");
        command.add(String.valueOf(step));
        command.add("--props");
        command.add(props);
        command.add("--name");
        command.add(name);
        command.add("--mode");
        command.add(mode);

        Process process = new ProcessBuilder(command).inheritIO().start();

        if (!process.waitFor(STEP_TIMEOUT_MIN, TimeUnit.MINUTES)) {
            process.destroyForcibly();
            process.waitFor();

            return -1;
        }

        return process.exitValue();
    }

    /**
     * One round trip step in its own JVM. MODE_NORMAL recovers with full log
     * replay, verifies and runs the next script; MODE_RELAXED only recovers
     * without full log replay and verifies; MODE_SCRIPT_ONLY only runs the
     * next script.
     */
    private int runStep(int step, String mode) throws IOException {

        File[]  files   = scripts();
        boolean relaxed = MODE_RELAXED.equals(mode);

        if (step > 0 && !MODE_SCRIPT_ONLY.equals(mode)) {
            String       id       = "roundtrip " + files[step - 1].getName();
            List<String> problems = new ArrayList<>();

            if (relaxed) {
                problems.add("opened without hsqldb.full_log_replay=true");
            }

            try (Connection c = DriverManager.getConnection(relaxed ? url
                    : strictUrl, "sa", "");
                    Statement s = c.createStatement()) {
                s.execute("SCRIPT '" + sqlPath(after) + "'");
                checkIndexes(s, problems);

                if (relaxed) {
                    s.execute("SHUTDOWN IMMEDIATELY");
                }
            } catch (SQLException e) {
                if (!relaxed) {
                    record(id, List.of(
                        "open with hsqldb.full_log_replay=true failed: "
                        + e.getMessage()));

                    return EXIT_REPLAY_FAILED;
                }

                problems.add("open after crash failed: " + e.getMessage());
                record(id, problems);

                return 0;
            }

            compareDumps(id, problems);
            record(id, problems);
        }

        if (step < files.length && !relaxed) {
            File file = files[step];

            record("script " + file.getName(), runScript(file));
            Files.deleteIfExists(before.toPath());
            Files.deleteIfExists(after.toPath());

            try (Connection c = DriverManager.getConnection(strictUrl, "sa",
                    "");
                    Statement s = c.createStatement()) {
                s.execute("SCRIPT '" + sqlPath(before) + "'");
                s.execute("SHUTDOWN IMMEDIATELY");
            } catch (SQLException e) {
                record("roundtrip " + file.getName(),
                       List.of("dump before crash failed: " + e.getMessage()));
            }
        }

        return 0;
    }

    private List<String> runScript(File file) {

        List<String>          problems = new ArrayList<>();
        ByteArrayOutputStream buffer   = new ByteArrayOutputStream();
        PrintStream           out      = System.out;

        System.setOut(new PrintStream(new Tee(out, buffer), true));

        try (Connection c = DriverManager.getConnection(url, "sa", "")) {
            TestUtil.testScript(c, file.getAbsolutePath(),
                                new FileReader(file));
        } catch (Throwable t) {
            problems.add("exception: " + t);
        } finally {
            System.out.flush();
            System.setOut(out);
        }

        String[] lines = new String(buffer.toByteArray()).split("\\R");

        for (int i = 0; i < lines.length; i++) {
            for (String marker : ERROR_MARKERS) {
                if (lines[i].contains(marker)) {
                    problems.add(truncate(lines[i].trim(), 500));

                    // the expected and actual results follow on the next lines
                    for (int j = i + 1; j < Math.min(i + 6, lines.length);
                            j++) {
                        problems.add("    " + truncate(lines[j], 300));
                    }

                    break;
                }
            }
        }

        return problems;
    }

    /**
     * Appends the result of one check to workDir/results.raw (one line per
     * problem, an id without problems is OK) and to details.log.
     */
    private void record(String id, List<String> problems) throws IOException {

        String       fullId = name.isEmpty() ? id
                                             : name + " " + id;
        List<String> raw    = new ArrayList<>();
        List<String> detail = new ArrayList<>();

        System.out.println((name.isEmpty() ? ""
                                           : "[" + name + "] ") + (problems
                                           .isEmpty() ? "OK "
                                                      : "FAIL ") + id);

        if (problems.isEmpty()) {
            return;
        }

        detail.add("=== " + fullId);

        for (String problem : problems) {
            detail.add(problem);
            raw.add(fullId);
        }

        Files.write(rawResults.toPath(), raw, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        Files.write(new File(workDir, "details.log").toPath(), detail,
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND);
    }

    private void info(String id, List<String> lines) throws IOException {

        List<String> detail = new ArrayList<>();

        detail.add("--- info " + (name.isEmpty() ? id
                                                 : name + " " + id));
        detail.addAll(lines);
        Files.write(new File(workDir, "details.log").toPath(), detail,
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND);
    }

    private void writeReport(File report) throws IOException {

        TreeSet<String> ids = new TreeSet<>();

        if (rawResults.exists()) {
            ids.addAll(Files.readAllLines(rawResults.toPath(),
                                          StandardCharsets.UTF_8));
        }

        Files.write(report.toPath(), ids, StandardCharsets.UTF_8);
        System.out.println((name.isEmpty() ? ""
                                           : "[" + name + "] ") + "failed: "
                                           + ids.size());
    }

    /**
     * Checks the indexes of CACHED tables. The result has one "rows M" line
     * per table followed by one "readable rows N" line per index; lines with
     * an empty table name report errors, loops or unordered nodes.
     */
    private static void checkIndexes(Statement s,
                                     List<String> problems)
                                     throws SQLException {

        try (ResultSet rs = s.executeQuery("PERFORM CHECK ALL TABLE INDEX")) {
            String table = "";
            long   rows  = -1;

            while (rs.next()) {
                String tableName = rs.getString(1);
                String indexName = rs.getString(2);
                String info      = rs.getString(3);

                if (tableName == null || tableName.isEmpty()) {
                    problems.add("index check " + table + ": " + info);
                } else if ((indexName == null || indexName.isEmpty())
                           && info.startsWith("rows ")) {
                    table = tableName;
                    rows  = Long.parseLong(info.substring(5).trim());
                } else if (info.startsWith("readable rows ")) {
                    long readable =
                        Long.parseLong(info.substring(14).trim());

                    if (readable != rows) {
                        problems.add("index check " + tableName + "."
                                     + indexName + ": readable rows "
                                     + readable + " of " + rows);
                    }
                }
            }
        }
    }

    /**
     * Compares the dumps as multisets of lines. Row order within a table can
     * legitimately differ after replay, so the line order is not compared.
     */
    private void compareDumps(String id,
                              List<String> problems) throws IOException {

        List<String> beforeLines = Files.readAllLines(before.toPath(),
            StandardCharsets.ISO_8859_1);
        List<String> afterLines = Files.readAllLines(after.toPath(),
            StandardCharsets.ISO_8859_1);
        List<String> raw = diff(beforeLines, afterLines, false);

        if (raw.isEmpty()) {
            return;
        }

        List<String> normalized = diff(beforeLines, afterLines, true);

        if (normalized.size() < raw.size()) {
            List<String> lines = new ArrayList<>();

            lines.add("normalized differences:");

            for (String line : raw) {
                String text = line.substring(2);

                // still different after normalization: reported below
                if (normalized.contains(line.substring(0, 2)
                                        + normalize(text))) {
                    continue;
                }

                if (lines.size() <= MAX_DETAIL_LINES) {
                    lines.add(line + "   [" + ruleFor(text) + "]");
                }
            }

            info(id, lines);
        }

        if (normalized.isEmpty()) {
            return;
        }

        problems.add("dump differs after recovery: " + normalized.size()
                     + " lines (- before crash only, + after recovery only)");
        problems.addAll(normalized.subList(0, Math.min(normalized.size(),
                MAX_DETAIL_LINES)));
    }

    private static List<String> diff(List<String> beforeLines,
                                     List<String> afterLines,
                                     boolean normalize) {

        Map<String, Integer> counts = new TreeMap<>();

        for (String line : beforeLines) {
            counts.merge(normalize ? normalize(line)
                                   : line, 1, Integer::sum);
        }

        for (String line : afterLines) {
            counts.merge(normalize ? normalize(line)
                                   : line, -1, Integer::sum);
        }

        List<String> result = new ArrayList<>();

        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            int count = entry.getValue();

            for (int i = 0; i < Math.abs(count); i++) {
                result.add((count > 0 ? "- "
                                      : "+ ") + truncate(entry.getKey(),
                                      300));
            }
        }

        return result;
    }

    private static String normalize(String line) {

        for (Normalizer n : NORMALIZERS) {
            line = n.apply(line);
        }

        return line;
    }

    private static String ruleFor(String line) {

        for (Normalizer n : NORMALIZERS) {
            if (!n.apply(line).equals(line)) {
                return n.description;
            }
        }

        return "equal to the other side after normalization";
    }

    private static String sqlPath(File file) {
        return file.getAbsolutePath().replace('\\', '/').replace("'", "''");
    }

    private static String truncate(String s, int length) {
        return s.length() <= length ? s
                                    : s.substring(0, length) + "...";
    }

    private static void deleteRecursively(Path path) throws IOException {

        if (!Files.exists(path)) {
            return;
        }

        try (Stream<Path> paths = Files.walk(path)) {
            paths.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.delete(p);
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
            });
        }
    }

    /**
     * A regex rewrite. With a null replacement, the matched punctuation is
     * kept and the whitespace around it removed in the whole line.
     */
    private static final class Normalizer {

        final String  description;
        final Pattern pattern;
        final String  replacement;

        Normalizer(String description, String regex, String replacement) {
            this.description = description;
            this.pattern     = Pattern.compile(regex);
            this.replacement = replacement;
        }

        String apply(String line) {

            if (replacement != null) {
                return pattern.matcher(line).replaceAll(replacement);
            }

            if (!pattern.matcher(line).find()) {
                return line;
            }

            return line.replaceAll("\\s*([(),])\\s*", "$1");
        }
    }

    private static final class Tee extends OutputStream {

        private final OutputStream first;
        private final OutputStream second;

        Tee(OutputStream first, OutputStream second) {
            this.first  = first;
            this.second = second;
        }

        public void write(int b) throws IOException {
            first.write(b);
            second.write(b);
        }

        public void write(byte[] b, int off, int len) throws IOException {
            first.write(b, off, len);
            second.write(b, off, len);
        }

        public void flush() throws IOException {
            first.flush();
            second.flush();
        }
    }
}
