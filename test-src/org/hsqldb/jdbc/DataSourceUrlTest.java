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
package org.hsqldb.jdbc;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;

import org.hsqldb.jdbc.pool.JDBCPooledDataSource;
import org.hsqldb.jdbc.pool.JDBCXADataSource;
import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * All data sources accept the same URLs and report a wrong one.
 */
@ForSubject(JDBCCommonDataSource.class)
public class DataSourceUrlTest extends TestCase {

    private static int number;

    private interface Source {
        Connection open(String url) throws Exception;
    }

    private static Map<String, Source> getSources() {

        Map<String, Source> sources = new LinkedHashMap<>();

        sources.put("JDBCDataSource", url -> {
            JDBCDataSource source = new JDBCDataSource();

            setUp(source, url);

            return source.getConnection();
        });
        sources.put("JDBCDataSource with a user", url -> {
            JDBCDataSource source = new JDBCDataSource();

            source.setUrl(url);

            return source.getConnection("SA", "");
        });
        sources.put("JDBCPooledDataSource", url -> {
            JDBCPooledDataSource source = new JDBCPooledDataSource();

            setUp(source, url);

            return source.getPooledConnection().getConnection();
        });
        sources.put("JDBCPooledDataSource with a user", url -> {
            JDBCPooledDataSource source = new JDBCPooledDataSource();

            source.setUrl(url);

            return source.getPooledConnection("SA", "").getConnection();
        });
        sources.put("JDBCXADataSource", url -> {
            JDBCXADataSource source = new JDBCXADataSource();

            setUp(source, url);

            return source.getXAConnection().getConnection();
        });
        sources.put("JDBCXADataSource with a user", url -> {
            JDBCXADataSource source = new JDBCXADataSource();

            setUp(source, url);

            return source.getXAConnection("SA", "").getConnection();
        });
        sources.put("JDBCPool", url -> {
            JDBCPool pool = new JDBCPool(2);

            pool.setUrl(url);
            pool.setUser("SA");
            pool.setPassword("");
            pool.setLoginTimeout(1);

            return pool.getConnection();
        });
        sources.put("JDBCPool with a user", url -> {
            JDBCPool pool = new JDBCPool(2);

            pool.setUrl(url);
            pool.setLoginTimeout(1);

            return pool.getConnection("SA", "");
        });

        return sources;
    }

    private static void setUp(JDBCCommonDataSource source, String url) {
        source.setUrl(url);
        source.setUser("SA");
        source.setPassword("");
    }

    private static void check(Connection c) throws SQLException {

        ResultSet r = c.createStatement().executeQuery("VALUES 1");

        assertTrue(r.next());
        assertEquals(1, r.getInt(1));
        c.close();
    }

    public void testUrls() throws Exception {

        for (Map.Entry<String, Source> entry : getSources().entrySet()) {
            for (String url : new String[] {
                "jdbc:hsqldb:mem:%d", "mem:%d", "jdbc:hsqldb:mem:%d;x=1",
                "mem:%d;hsqldb.tx=mvcc", "JDBC:HSQLDB:MEM:%d"
            }) {
                check(entry.getValue().open(
                    url.replace("%d", "sourceurl" + number++)));
            }
        }
    }

    public void testWrongUrls() throws Exception {

        for (Map.Entry<String, Source> entry : getSources().entrySet()) {
            for (String url : new String[] {
                null, "jdbc:other:mem:x", "jdbc:", "jdbc:hsqldb",
                "jdbc:hsqldb:hsql://localhost:x/y", "hsql://localhost:x/y"
            }) {
                try {
                    entry.getValue().open(url);
                    fail(entry.getKey() + ": " + url);
                } catch (SQLException e) {
                    assertEquals(entry.getKey() + ": " + url, "S1000",
                                 e.getSQLState());
                }
            }
        }
    }

    /**
     * A pool can be used after the URL is corrected.
     */
    public void testCorrectedUrl() throws Exception {

        JDBCPool pool = new JDBCPool(2);

        pool.setUser("SA");
        pool.setPassword("");
        pool.setLoginTimeout(1);

        for (int i = 0; i < 3; i++) {
            for (String url : new String[]{ null, "jdbc:other:mem:x" }) {
                pool.setUrl(url);

                try {
                    pool.getConnection();
                    fail();
                } catch (SQLException e) {}
            }
        }

        pool.setUrl("jdbc:hsqldb:mem:sourceurl" + number++);

        Connection first  = pool.getConnection();
        Connection second = pool.getConnection();

        check(first);
        check(second);
        pool.close(0);
    }

    /**
     * XA connections need the user of the data source.
     */
    public void testOtherUserOfXA() throws Exception {

        JDBCXADataSource source = new JDBCXADataSource();

        setUp(source, "mem:sourceurl" + number++);

        for (String[] user : new String[][] {
            { "SA", "x" }, { "OTHER", "" }
        }) {
            try {
                source.getXAConnection(user[0], user[1]);
                fail();
            } catch (SQLException e) {
                assertEquals("28000", e.getSQLState());
            }
        }

        for (String[] user : new String[][] {
            { null, "" }, { "SA", null }
        }) {
            try {
                source.getXAConnection(user[0], user[1]);
                fail();
            } catch (SQLException e) {
                assertEquals("S1000", e.getSQLState());
            }
        }
    }
}
