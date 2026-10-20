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


import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.jacoco.core.analysis.Analyzer;
import org.jacoco.core.analysis.CoverageBuilder;
import org.jacoco.core.analysis.IClassCoverage;
import org.jacoco.core.analysis.ICounter;
import org.jacoco.core.analysis.IMethodCoverage;
import org.jacoco.core.tools.ExecFileLoader;

/**
 * Prints line and branch coverage of the persistence code from JaCoCo exec
 * files: a package summary and the missed lines of the methods involved in
 * logging, checkpoint and crash recovery.
 *
 * usage (single-file source launch, JaCoCo core/report and ASM on the
 * classpath): java -cp ... testkit/Coverage.java classesDir exec...
 */
public class Coverage {

    static final String[] PACKAGES = {
        "org/hsqldb", "org/hsqldb/persist", "org/hsqldb/scriptio",
        "org/hsqldb/rowio", "org/hsqldb/lib"
    };

    static final String[][] METHODS = {
        { "org/hsqldb/persist/Log", "*" },
        { "org/hsqldb/persist/Logger", "open,close,checkpoint,checkpointInternal,writeCommitStatement,synchLog,setWriteDelay" },
        { "org/hsqldb/persist/DataFileCache", "open,restoreBackup,restoreBackupIncremental,reset,release,close,saveRows,saveRow,copyShadow,setFileModified,defrag" },
        { "org/hsqldb/persist/RAShadowFile", "*" },
        { "org/hsqldb/persist/ScriptRunner", "*" },
        { "org/hsqldb/scriptio/ScriptWriterBase", "forceSync,sync,close,run,start,stop,setWriteDelay" },
        { "org/hsqldb/scriptio/ScriptWriterText", "writeCommitStatement,writeDeleteStatement,writeInsertStatement,writeOtherStatement,writeSequenceStatement" },
        { "org/hsqldb/scriptio/ScriptReaderText", "readLoggedStatement" },
        { "org/hsqldb/persist/HsqlDatabaseProperties", "setDBModified,getDBModified,save,load" },
        { "org/hsqldb/lib/FileUtil", "renameWithOverwrite,renameElementOrCopy" },
        { "org/hsqldb/persist/LobManager", "synch,deleteUnusedLobs" },
        { "org/hsqldb/persist/DataFileDefrag", "process" },
        { "org/hsqldb/TransactionManagerCommon", "persistCommit" },
    };

    public static void main(String[] args) throws Exception {

        ExecFileLoader loader = new ExecFileLoader();

        for (int i = 1; i < args.length; i++) {
            loader.load(new File(args[i]));
        }

        CoverageBuilder builder = new CoverageBuilder();
        Analyzer analyzer = new Analyzer(loader.getExecutionDataStore(),
                                         builder);

        analyzer.analyzeAll(new File(args[0], "org/hsqldb"));

        Map<String, int[]>          packages = new TreeMap<>();
        Map<String, IClassCoverage> classes  = new HashMap<>();

        for (IClassCoverage cc : builder.getClasses()) {
            String name = cc.getName();

            if (name.startsWith("org/hsqldb/test/")
                    || name.startsWith("org/hsqldb/testkit/")
                    || name.startsWith("org/hsqldb/sample/")) {
                continue;
            }

            classes.put(name, cc);

            int[] c = packages.computeIfAbsent(cc.getPackageName(),
                                               k -> new int[4]);

            c[0] += cc.getLineCounter().getCoveredCount();
            c[1] += cc.getLineCounter().getTotalCount();
            c[2] += cc.getBranchCounter().getCoveredCount();
            c[3] += cc.getBranchCounter().getTotalCount();
        }

        int[] all = new int[4];

        for (int[] c : packages.values()) {
            for (int i = 0; i < 4; i++) {
                all[i] += c[i];
            }
        }

        System.out.printf("%-28s %8s %8s%n", "package", "lines", "branches");
        System.out.printf("%-28s %7.1f%% %7.1f%%%n", "all (no test/sample)",
                          pct(all[0], all[1]), pct(all[2], all[3]));

        for (String p : PACKAGES) {
            int[] c = packages.get(p);

            if (c != null) {
                System.out.printf("%-28s %7.1f%% %7.1f%%   (%d/%d lines)%n",
                                  p, pct(c[0], c[1]), pct(c[2], c[3]), c[0],
                                  c[1]);
            }
        }

        System.out.println();

        for (String[] m : METHODS) {
            IClassCoverage cc = classes.get(m[0]);

            if (cc == null) {
                System.out.println("missing " + m[0]);

                continue;
            }

            Set<String> wanted = new HashSet<>(Arrays.asList(m[1].split(",")));

            System.out.printf("== %s  lines %.0f%%  branches %.0f%%%n",
                              m[0].substring(m[0].lastIndexOf('/') + 1),
                              pct(cc.getLineCounter().getCoveredCount(),
                                  cc.getLineCounter().getTotalCount()),
                              pct(cc.getBranchCounter().getCoveredCount(),
                                  cc.getBranchCounter().getTotalCount()));

            for (IMethodCoverage mc : cc.getMethods()) {
                if (!wanted.contains("*") && !wanted.contains(mc.getName())) {
                    continue;
                }

                List<Integer> missed = new ArrayList<>();

                for (int l = mc.getFirstLine(); l <= mc.getLastLine(); l++) {
                    if (mc.getLine(l).getStatus() == ICounter.NOT_COVERED) {
                        missed.add(l);
                    }
                }

                System.out.printf(
                    "   %-26s L%4d  lines %3.0f%%  br %3.0f%%  missed: %s%n",
                    mc.getName(), mc.getFirstLine(),
                    pct(mc.getLineCounter().getCoveredCount(),
                        mc.getLineCounter().getTotalCount()),
                    pct(mc.getBranchCounter().getCoveredCount(),
                        mc.getBranchCounter().getTotalCount()),
                    ranges(missed));
            }
        }
    }

    static double pct(int covered, int total) {
        return total == 0 ? 100.0
                          : 100.0 * covered / total;
    }

    static String ranges(List<Integer> lines) {

        if (lines.isEmpty()) {
            return "-";
        }

        StringBuilder sb    = new StringBuilder();
        int           start = lines.get(0);
        int           prev  = start;

        for (int i = 1; i <= lines.size(); i++) {
            if (i < lines.size() && lines.get(i) == prev + 1) {
                prev = lines.get(i);

                continue;
            }

            if (sb.length() > 0) {
                sb.append(',');
            }

            sb.append(start == prev ? String.valueOf(start)
                                    : start + "-" + prev);

            if (i < lines.size()) {
                start = prev = lines.get(i);
            }
        }

        return sb.toString();
    }
}
