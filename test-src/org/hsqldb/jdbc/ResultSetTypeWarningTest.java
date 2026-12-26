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
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLWarning;
import java.sql.Statement;

import org.hsqldb.error.ErrorCode;

import junit.framework.TestCase;

/**
 * A type or concurrency of results that is not supported is replaced by the
 * closest supported one, with a warning on the connection.
 */
public class ResultSetTypeWarningTest extends TestCase {

    private Connection connection;

    protected void setUp() throws Exception {

        Class.forName("org.hsqldb.jdbc.JDBCDriver");

        connection = DriverManager.getConnection("jdbc:hsqldb:mem:rswarn",
                                                 "SA", "");

        try (Statement st = connection.createStatement()) {
            st.execute("CREATE TABLE T(ID INT PRIMARY KEY, V INT)");
        }

        connection.clearWarnings();
    }

    protected void tearDown() throws Exception {

        try (Statement st = connection.createStatement()) {
            st.execute("SHUTDOWN");
        }
    }

    public void testStatement() throws Exception {

        connection.createStatement(ResultSet.TYPE_SCROLL_INSENSITIVE,
                                   ResultSet.CONCUR_UPDATABLE);
        assertWarnings();

        // no matter how many statements are created
        for (int i = 0; i < 100; i++) {
            Statement st = connection.createStatement(
                ResultSet.TYPE_SCROLL_SENSITIVE, ResultSet.CONCUR_READ_ONLY);

            assertEquals(ResultSet.TYPE_SCROLL_INSENSITIVE,
                         st.getResultSetType());
        }

        assertWarnings(ErrorCode.W_36501);
        connection.clearWarnings();
        assertWarnings();
    }

    public void testPreparedStatement() throws Exception {

        String select = "SELECT ID, V FROM T";
        String sum    = "SELECT SUM(V) FROM T";

        prepare(select, ResultSet.TYPE_FORWARD_ONLY,
                ResultSet.CONCUR_UPDATABLE);
        assertWarnings();
        prepare(sum, ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY);
        assertWarnings();
        prepare(select, ResultSet.TYPE_SCROLL_SENSITIVE,
                ResultSet.CONCUR_UPDATABLE);
        assertWarnings(ErrorCode.W_36501);
        prepare(sum, ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_UPDATABLE);
        assertWarnings(ErrorCode.W_36502);
        prepare(sum, ResultSet.TYPE_SCROLL_SENSITIVE,
                ResultSet.CONCUR_UPDATABLE);
        assertWarnings(ErrorCode.W_36502, ErrorCode.W_36501);
    }

    /**
     * There is no result that could be of another type.
     */
    public void testUpdate() throws Exception {

        prepare("UPDATE T SET V = 1", ResultSet.TYPE_SCROLL_SENSITIVE,
                ResultSet.CONCUR_UPDATABLE);
        assertWarnings();
    }

    private void prepare(String sql, int type,
                         int concurrency) throws Exception {

        try (PreparedStatement ps = connection.prepareStatement(sql, type,
                concurrency)) {}
    }

    private void assertWarnings(int... codes) throws Exception {

        SQLWarning warning = connection.getWarnings();

        for (int code : codes) {
            assertNotNull("warning " + code, warning);
            assertEquals(-code, warning.getErrorCode());

            warning = warning.getNextWarning();
        }

        assertNull(String.valueOf(warning), warning);
    }
}
