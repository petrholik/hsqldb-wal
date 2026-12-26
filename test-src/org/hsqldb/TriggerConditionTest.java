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

package org.hsqldb;

import java.io.File;

import java.nio.file.Files;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import java.util.Collections;
import java.util.Set;
import java.util.TreeSet;

import junit.framework.TestCase;

import org.hsqldb.testbase.ForSubject;
import org.hsqldb.trigger.Trigger;

/**
 * The WHEN condition of a trigger.
 */
@ForSubject(TriggerDef.class)
public class TriggerConditionTest extends TestCase {

    /** the triggers that were fired for the row with the id */
    private static final Set<String> fired =
        Collections.synchronizedSet(new TreeSet<>());

    public static class JavaTrigger implements Trigger {

        public void fire(
                int type,
                String triggerName,
                String tableName,
                String[] columnNames,
                Object[] oldRow,
                Object[] newRow) {
            fired.add(triggerName + " " + newRow[0]);
        }
    }

    private File   dir;
    private String url;

    protected void setUp() throws Exception {
        dir = Files.createTempDirectory("trigger").toFile();
        url = "jdbc:hsqldb:file:" + dir + "/db";
    }

    protected void tearDown() {
        delete(dir);
    }

    private static void delete(File file) {

        File[] files = file.listFiles();

        if (files != null) {
            for (File f : files) {
                delete(f);
            }
        }

        file.delete();
    }

    /** QUEUE and NOWAIT are accepted before and after WHEN */
    public void testQueue() throws Exception {

        String   when    = "WHEN (n.id > 1) ";
        String[] options = {
            when, "QUEUE 5 " + when, when + "QUEUE 5 ", when + "QUEUE 0 ",
            "QUEUE 7 NOWAIT " + when, when + "QUEUE 7 NOWAIT ",
            "QUEUE 7 " + when + "NOWAIT ", "QUEUE 5 ", "QUEUE 7 NOWAIT ", ""
        };
        String   expected = null;

        try (Connection c = DriverManager.getConnection(url, "SA", "");
                Statement s = c.createStatement()) {
            for (int i = 0; i < options.length; i++) {
                s.execute("CREATE TABLE t" + i + "(id INT PRIMARY KEY)");
                s.execute("CREATE TRIGGER tr" + i + " AFTER INSERT ON t" + i
                          + " REFERENCING NEW ROW AS n FOR EACH ROW "
                          + options[i] + "CALL \"" + JavaTrigger.class.getName()
                          + "\"");
            }

            expected = script(s);

            s.execute("SHUTDOWN");
        }

        for (int i = 0; i < 2; i++) {
            try (Connection c = DriverManager.getConnection(url, "SA", "");
                    Statement s = c.createStatement()) {
                assertEquals(expected, script(s));
                s.execute("SHUTDOWN SCRIPT");
            }
        }
    }

    /** the triggers in the script */
    private static String script(Statement s) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (ResultSet rs = s.executeQuery("SCRIPT")) {
            while (rs.next()) {
                if (rs.getString(1).startsWith("CREATE TRIGGER")) {
                    sb.append(rs.getString(1)).append('\n');
                }
            }
        }

        assertTrue(sb.toString(),
                   sb.indexOf("TR5") > 0 && sb.indexOf("QUEUE 7 NOWAIT") > 0);

        return sb.toString();
    }
}
