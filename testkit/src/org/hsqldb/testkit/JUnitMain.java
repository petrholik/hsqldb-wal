package org.hsqldb.testkit;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.junit.internal.TextListener;
import org.junit.runner.Description;
import org.junit.runner.JUnitCore;
import org.junit.runner.Result;
import org.junit.runner.notification.Failure;
import org.junit.runner.notification.RunListener;

/**
 * Runs JUnit test classes and writes one line per failed test
 * ("Class#method") to a report file, for comparison with a baseline.
 *
 * usage: JUnitMain reportFile class...
 */
public final class JUnitMain {

    public static void main(String[] args) throws IOException {

        File           report   = new File(args[0]);
        List<Class<?>> classes  = new ArrayList<>();
        List<String>   failures = Collections.synchronizedList(
            new ArrayList<>());

        for (int i = 1; i < args.length; i++) {
            try {
                classes.add(Class.forName(args[i]));
            } catch (Throwable t) {
                failures.add(args[i] + "#<load>");
                System.out.println("cannot load " + args[i] + ": " + t);
            }
        }

        JUnitCore core = new JUnitCore();

        core.addListener(new TextListener(System.out));
        core.addListener(new RunListener() {

            public void testFailure(Failure failure) {
                failures.add(id(failure.getDescription()));
            }
        });

        Result result = core.run(classes.toArray(new Class<?>[0]));
        List<String> lines = new ArrayList<>(failures);

        Collections.sort(lines);
        Files.write(report.toPath(), lines, StandardCharsets.UTF_8);
        System.out.println("tests run: " + result.getRunCount() + ", failed: "
                           + result.getFailureCount() + ", ignored: "
                           + result.getIgnoreCount());

        // tests may leave non-daemon threads behind (servers, timers)
        System.exit(0);
    }

    static String id(Description description) {

        String className  = description.getClassName();
        String methodName = description.getMethodName();
        String id = methodName == null ? className
                                       : className + "#" + methodName;

        return id.replaceAll("[\\r\\n\\t]+", " ");
    }
}
