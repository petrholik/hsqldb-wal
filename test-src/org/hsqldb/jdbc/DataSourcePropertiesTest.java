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

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Properties;

import org.hsqldb.jdbc.pool.JDBCPooledDataSource;
import org.hsqldb.testbase.ForSubject;

import junit.framework.TestCase;

/**
 * The connection properties of a data source are used for each user.
 */
@ForSubject(JDBCCommonDataSource.class)
public class DataSourcePropertiesTest extends TestCase {

    private static int number;

    private interface Source {
        Connection open(
                Properties props,
                String url,
                String user,
                String password)
                throws SQLException;
    }

    private static final Source[] SOURCES = {
        (props, url, user, password) -> {
            JDBCDataSource source = new JDBCDataSource();

            source.setProperties(props);
            source.setUrl(url);
            source.setUser("NOBODY");
            source.setPassword("none");

            return source.getConnection(user, password);
        }, (props, url, user, password) -> {
            JDBCDataSource source = new JDBCDataSource();

            source.setProperties(props);
            source.setUrl(url);
            source.setUser(user);
            source.setPassword(password);

            return source.getConnection();
        }, (props, url, user, password) -> {
            JDBCPooledDataSource source = new JDBCPooledDataSource();

            source.setProperties(props);
            source.setUrl(url);
            source.setUser("NOBODY");
            source.setPassword("none");

            return source.getPooledConnection(user, password).getConnection();
        }, (props, url, user, password) -> {
            JDBCPooledDataSource source = new JDBCPooledDataSource();

            source.setProperties(props);
            source.setUrl(url);
            source.setUser(user);
            source.setPassword(password);

            return source.getPooledConnection().getConnection();
        }, (props, url, user, password) -> {
            JDBCPool pool = new JDBCPool(2);

            pool.setProperties(props);
            pool.setUrl(url);
            pool.setLoginTimeout(1);

            return pool.getConnection(user, password);
        }
    };

    /**
     * A database that does not exist is not created with ifexists=true.
     */
    public void testIfExists() throws Exception {

        File file = File.createTempFile("datasource", "");

        assertTrue(file.delete());

        Properties props = new Properties();

        props.setProperty("ifexists", "true");

        for (int i = 0; i < SOURCES.length; i++) {
            try {
                SOURCES[i].open(props, "jdbc:hsqldb:file:" + file.getPath(),
                                "SA", "");
                fail(i + " has created a database");
            } catch (SQLException e) {}

            assertFalse(new File(file.getPath() + ".script").exists());
            assertFalse(new File(file.getPath() + ".lck").exists());
        }
    }

    /**
     * The user and the password of the call have precedence, the properties of
     * the data source do not change.
     */
    public void testUsers() throws Exception {

        String url = "jdbc:hsqldb:mem:sourceprops" + number++;

        try (Connection c = DriverManager.getConnection(url, "SA", "")) {
            c.createStatement().execute("CREATE USER u PASSWORD 'p'");

            for (int i = 0; i < SOURCES.length; i++) {
                Properties props = new Properties();

                props.setProperty("user", "WRONG");
                props.setProperty("password", "wrong");

                for (String[] user : new String[][] {
                    { "SA", "" }, { "U", "p" }
                }) {
                    try (Connection x = SOURCES[i].open(props, url, user[0],
                                                        user[1])) {
                        assertEquals(user[0], x.getMetaData().getUserName());
                    }
                }

                assertEquals("WRONG", props.getProperty("user"));

                try {
                    SOURCES[i].open(props, url, "U", "wrong");
                    fail(String.valueOf(i));
                } catch (SQLException e) {}
            }
        }
    }

    public void testSeveralUsers() throws Exception {

        String url = "jdbc:hsqldb:mem:sourceprops" + number++;

        try (Connection c = DriverManager.getConnection(url, "SA", "")) {
            c.createStatement().execute("CREATE USER u PASSWORD 'p'");

            JDBCDataSource source = new JDBCDataSource();

            source.setUrl(url);
            source.setUser("SA");
            source.setPassword("");

            for (int i = 0; i < 2; i++) {
                assertEquals("SA", source.getConnection().getMetaData()
                                         .getUserName());
                assertEquals("U", source.getConnection("U", "p").getMetaData()
                                        .getUserName());
            }

            for (String[] user : new String[][] {
                { null, "p" }, { "U", null }
            }) {
                try {
                    source.getConnection(user[0], user[1]);
                    fail();
                } catch (SQLException e) {
                    assertEquals("S1000", e.getSQLState());
                }
            }
        }
    }
}
