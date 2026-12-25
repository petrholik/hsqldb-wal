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


package org.hsqldb.index;

import java.io.File;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import org.hsqldb.RowAVL;
import org.hsqldb.Session;
import org.hsqldb.Table;
import org.hsqldb.jdbc.JDBCConnection;
import org.hsqldb.navigator.RowIterator;
import org.hsqldb.persist.PersistentStore;
import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * PERFORM CHECK INDEX finds and repairs a damaged index of a CACHED table, with
 * both formats of the index nodes.
 */
@ForSubject(IndexAVLCheck.class)
public class IndexCheckTest extends TestCase {

    private File       dir;
    private Connection c;

    protected void setUp() throws Exception {

        super.setUp();
        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        dir = Files.createTempDirectory("hsqldb-check").toFile();
    }

    protected void tearDown() throws Exception {

        if (c != null) {
            execute("SHUTDOWN IMMEDIATELY");
            c.close();
        }

        File[] files = dir.listFiles();

        for (int i = 0; files != null && i < files.length; i++) {
            files[i].delete();
        }

        dir.delete();
        super.tearDown();
    }

    public void testCheck() throws Exception {
        checkIndexes("");
    }

    public void testCheckLargeData() throws Exception {
        checkIndexes(";hsqldb.large_data=true");
    }

    private void checkIndexes(String properties) throws Exception {

        c = DriverManager.getConnection("jdbc:hsqldb:file:"
                                        + dir.getPath().replace('\\', '/')
                                        + "/test" + properties, "SA", "");

        execute("CREATE CACHED TABLE T(ID INT PRIMARY KEY, N INT)");
        execute("CREATE INDEX T_N ON T(N)");
        execute("INSERT INTO T SELECT X, MOD(X, 50)"
                + " FROM UNNEST(SEQUENCE_ARRAY(1, 300, 1)) AS S(X)");
        assertEquals("rows 300|readable rows 300|readable rows 300|",
                     check("PERFORM CHECK ALL TABLE INDEX"));

        // the node of a row in the index T_N has lost its pointers
        Session session = (Session) ((JDBCConnection) c).getSession();
        Table table = session.getDatabase().schemaManager.getUserTable("T",
            "PUBLIC");
        PersistentStore store = table.getRowStore(session);
        RowIterator     it    = table.getIndex(1).firstRow(store);

        for (int i = 0; i < 100; i++) {
            assertTrue(it.next());
        }

        NodeAVL node = ((RowAVL) it.getCurrentRow()).getNode(1);

        while (node.getChildCount() == 0) {
            assertTrue(it.next());

            node = ((RowAVL) it.getCurrentRow()).getNode(1);
        }

        node.delete();

        String damaged = check("PERFORM CHECK ALL TABLE INDEX");

        assertTrue(damaged,
                   damaged.startsWith("rows 300|readable rows 300|")
                   && !damaged.endsWith("|readable rows 300|"));

        String repaired = check("PERFORM CHECK ALL TABLE INDEX AND FIX");

        assertTrue(repaired, repaired.length() > damaged.length());
        assertEquals("rows 300|readable rows 300|readable rows 300|",
                     check("PERFORM CHECK ALL TABLE INDEX"));

        try (Statement st = c.createStatement();
                ResultSet rs = st.executeQuery(
                    "SELECT COUNT(ID) FROM T WHERE N >= 0")) {
            rs.next();
            assertEquals(300, rs.getInt(1));
        }
    }

    private String check(String sql) throws SQLException {

        StringBuilder sb = new StringBuilder();

        try (Statement st = c.createStatement();
                ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                sb.append(rs.getString(3)).append('|');
            }
        }

        return sb.toString();
    }

    private void execute(String sql) throws SQLException {

        try (Statement st = c.createStatement()) {
            st.execute(sql);
        }
    }
}
