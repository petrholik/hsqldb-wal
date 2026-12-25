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

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * COUNT without a condition is taken from the number of rows in the table, but
 * a system-versioned table has the history of its rows in it too.
 */
@ForSubject(QuerySpecification.class)
public class SystemVersionedCountTest extends TestCase {

    private Connection c;

    protected void setUp() throws Exception {

        super.setUp();
        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        c = DriverManager.getConnection("jdbc:hsqldb:mem:versioned", "SA", "");
    }

    protected void tearDown() throws Exception {

        execute("SHUTDOWN");
        c.close();
        super.tearDown();
    }

    public void testCount() throws Exception {

        execute("CREATE TABLE T(ID INT PRIMARY KEY, N INT NOT NULL,"
                + " F TIMESTAMP(6) WITH TIME ZONE GENERATED ALWAYS AS ROW START,"
                + " E TIMESTAMP(6) WITH TIME ZONE GENERATED ALWAYS AS ROW END,"
                + " PERIOD FOR SYSTEM_TIME(F, E))");
        execute("INSERT INTO T(ID, N) VALUES (1, 1), (2, 2), (3, 3)");
        checkCounts("");

        // prepared before the table has the history
        try (PreparedStatement ps =
                c.prepareStatement("SELECT COUNT(*) FROM T")) {
            execute("ALTER TABLE T ADD SYSTEM VERSIONING");
            Thread.sleep(5);

            String start = query("SELECT CAST(CURRENT_TIMESTAMP AS VARCHAR(50))"
                                 + " FROM (VALUES 0)");

            Thread.sleep(5);
            execute("UPDATE T SET N = 5 WHERE ID = 1");
            execute("DELETE FROM T WHERE ID = 2");
            execute("INSERT INTO T(ID, N) VALUES (4, 4)");
            checkCounts("");

            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                assertEquals(3, rs.getInt(1));
            }

            assertEquals("5", query("SELECT COUNT(*) FROM T FOR SYSTEM_TIME FROM"
                + " TIMESTAMP '2000-01-01 00:00:00+0:00' TO"
                + " TIMESTAMP '9000-01-01 00:00:00+0:00'"));

            String asOf = " FOR SYSTEM_TIME AS OF TIMESTAMP '" + start + "'";

            execute("DELETE FROM T WHERE ID = 4");
            assertEquals("2", query("SELECT COUNT(*) FROM T"));
            assertEquals("3", query("SELECT COUNT(*) FROM T" + asOf));
            assertEquals("1 2 3",
                         query("SELECT GROUP_CONCAT(ID ORDER BY ID SEPARATOR"
                               + " ' ') FROM T" + asOf));
        }
    }

    private void checkCounts(String from) throws SQLException {
        assertEquals("3", query("SELECT COUNT(*) FROM T" + from));
        assertEquals("3", query("SELECT COUNT(ID) FROM T" + from));
        assertEquals("3", query("SELECT COUNT(DISTINCT ID) FROM T" + from));
        assertEquals("3", query("SELECT COUNT(N) FROM T" + from));
        assertEquals("3", query("SELECT COUNT(*) FROM T" + from
                                + " WHERE ID > 0"));
    }

    private String query(String sql) throws SQLException {

        try (Statement st = c.createStatement();
                ResultSet rs = st.executeQuery(sql)) {
            rs.next();

            return rs.getString(1);
        }
    }

    private void execute(String sql) throws SQLException {

        try (Statement st = c.createStatement()) {
            st.execute(sql);
        }
    }
}
