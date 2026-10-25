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
 * ("Class#method") to a report file, for comparison with the list of ignored
 * tests.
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
