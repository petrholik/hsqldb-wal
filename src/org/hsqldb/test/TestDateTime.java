/* Copyright (c) 2001-2026, The HSQL Development Group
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
 * Neither the name of the HSQL Development Group nor the names of its
 * contributors may be used to endorse or promote products derived from this
 * software without specific prior written permission.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
 * AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
 * IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE
 * ARE DISCLAIMED. IN NO EVENT SHALL HSQL DEVELOPMENT GROUP, HSQLDB.ORG,
 * OR CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL,
 * EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO,
 * PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES;
 * LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND
 * ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT
 * (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
 * SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */


package org.hsqldb.test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import java.text.DateFormat;

import java.util.Calendar;
import java.util.Date;
import java.util.TimeZone;

/**
 * Tests for normalisation of Time and Date values.
 * Based on the original test submission.
 * @author Miro Halas
 */
public class TestDateTime extends TestBase implements Categories.DateTime {

    static {
        TimeZone.setDefault(TimeZone.getTimeZone("Japan"));
    }

    public TestDateTime(String s) {
        super(s);
    }

    protected void setUp() throws Exception {

        super.setUp();

        Connection connection = newConnection();
        Statement  statement  = connection.createStatement();

        statement.execute("drop table time_test if exists");
        statement.execute("drop table date_test if exists");
        statement.execute("create table time_test(time_test time)");
        statement.execute("create table date_test(date_test date)");
        connection.close();
    }

    /**
     * Test the database support for Date objects. Date object ignores the time
     * portion of the Java Date.
     *
     * This class inserts date into database, then retrieve it back using
     * different java time
     *
     * @throws Throwable - an error has occured during test
     */
    public void testBasicDateSupport() throws Throwable {

        final String INSERT_DATE =
            "insert into date_test(date_test) values (?)";

        // See OracleTests class why we need to select tablename.*
        final String SELECT_DATE =
            "select date_test.* from date_test where date_test = ?";
        final String DELETE_DATE = "delete from date_test where date_test = ?";
        Calendar          calGenerate = Calendar.getInstance();
        java.sql.Date     insertDate;
        Connection        connection = newConnection();
        PreparedStatement insertStatement;
        int               iUpdateCount = 0;

        // Set date of my birthday ;-)
        calGenerate.clear(Calendar.MILLISECOND);
        calGenerate.set(1970, 0, 1, 1, 2, 3);

        insertDate      = new java.sql.Date(calGenerate.getTimeInMillis());
        insertStatement = connection.prepareStatement(INSERT_DATE);

        insertStatement.setDate(1, insertDate);

        iUpdateCount = insertStatement.executeUpdate();

        insertStatement.close();
        assertEquals(
            "Exactly one record with date data should have been inserted.",
            iUpdateCount,
            1);

        // Now select it back to be sure it is there
        PreparedStatement selectStatement = null;
        PreparedStatement deleteStatement = null;
        ResultSet         results         = null;
        java.sql.Date     retrievedDate   = null;
        boolean           bHasMoreThanOne;
        int               iDeletedCount = 0;

        // Set different time, since when we are dealing with just dates it
        // shouldn't matter
        calGenerate.clear(Calendar.MILLISECOND);
        calGenerate.set(1970, 0, 1, 1, 2, 3);

        java.sql.Date selectDate = new java.sql.Date(
            calGenerate.getTimeInMillis());

        selectStatement = connection.prepareStatement(SELECT_DATE);

        // try with setDate()
        selectStatement.setDate(1, selectDate);

        results = selectStatement.executeQuery();

        // Get the date from the database
        assertTrue("The inserted date is not in the database.", results.next());

        // try with setObject()
        selectStatement.setObject(1, selectDate);

        results = selectStatement.executeQuery();

        // Get the date from the database
        assertTrue("The inserted date is not in the database.", results.next());

        retrievedDate   = results.getDate(1);
        deleteStatement = connection.prepareStatement(DELETE_DATE);

        deleteStatement.setDate(1, insertDate);

        iDeletedCount = deleteStatement.executeUpdate();

        deleteStatement.close();
        assertEquals(
            "Exactly one record with date data shoud have been deleted.",
            iDeletedCount,
            1);

        boolean result = retrievedDate.toString()
                                      .startsWith(
                                          insertDate.toString()
                                                  .substring(0, 10));

        assertTrue(
            "The date retrieved from database "
            + DateFormat.getDateTimeInstance().format(retrievedDate)
            + " is not the same as the inserted one "
            + DateFormat.getDateTimeInstance().format(insertDate),
            result);
    }

    public void testBasicDefaultTimeSupport() throws Throwable {

        final String INSERT_TIME =
            "insert into time_test(time_test) values (?)";

        // See OracleTests class why we need to select tablename.*
        final String SELECT_TIME =
            "select time_test.* from time_test where time_test = ?";
        final String DELETE_TIME = "delete from time_test where time_test = ?";
        java.sql.Time     insertTime;
        Connection        connection = newConnection();
        PreparedStatement insertStatement;
        int               iUpdateCount = 0;

        insertTime      = new java.sql.Time(3600000);
        insertStatement = connection.prepareStatement(INSERT_TIME);

        insertStatement.setTime(1, insertTime);

        iUpdateCount = insertStatement.executeUpdate();

        insertStatement.close();
        assertEquals(
            "Exactly one record with time data shoud have been inserted.",
            iUpdateCount,
            1);

        // Now select it back to be sure it is there
        PreparedStatement selectStatement = null;
        PreparedStatement deleteStatement = null;
        ResultSet         results         = null;
        java.sql.Time     retrievedTime;
        int               iDeletedCount = 0;
        java.sql.Time     selectTime;

        selectStatement = connection.prepareStatement(SELECT_TIME);
        selectTime      = new java.sql.Time(3600000);

        selectStatement.setTime(1, selectTime);

        results = selectStatement.executeQuery();

        // Get the date from the database
        assertTrue("The inserted time is not in the database.", results.next());

        retrievedTime = results.getTime(1);

        //
        deleteStatement = connection.prepareStatement(DELETE_TIME);

        deleteStatement.setTime(1, insertTime);

        iDeletedCount = deleteStatement.executeUpdate();

        assertEquals(
            "Exactly one record with time data shoud have been deleted.",
            iDeletedCount,
            1);

        // And now test the date
        assertNotNull(
            "The inserted time shouldn't be retrieved as null from the database",
            retrievedTime);

        // Ignore milliseconds when comparing dates
        String  selectString    = selectTime.toString();
        String  retrievedString = retrievedTime.toString();
        boolean result          = retrievedString.equals(selectString);

        assertTrue(
            "The time retrieved from database "
            + DateFormat.getDateTimeInstance().format(retrievedTime)
            + " is not the same as the inserted one "
            + DateFormat.getDateTimeInstance().format(insertTime),
            result);
    }

    /**
     * Test the database support for Time objects. Time object ignores the date
     * portion of the Java Date.
     *
     * This class inserts time into database, then retrieve it back using
     * different java date and deletes it using cursor.
     *
     * Uses the already setup connection and transaction.
     * No need to close the connection since base class is doing it for us.
     *
     * @throws Throwable - an error has occured during test
     */
    public void testBasicTimeSupport() throws Throwable {

        final String INSERT_TIME =
            "insert into time_test(time_test) values (?)";

        // See OracleTests class why we need to select tablename.*
        final String SELECT_TIME =
            "select time_test.* from time_test where time_test = ?";
        final String DELETE_TIME = "delete from time_test where time_test = ?";
        Calendar          calGenerate = Calendar.getInstance();
        java.sql.Time     insertTime;
        Connection        connection = newConnection();
        PreparedStatement insertStatement;
        int               iUpdateCount = 0;

        // Set date of my birthday ;-)
        calGenerate.clear(Calendar.MILLISECOND);
        calGenerate.set(1970, 0, 1, 1, 2, 3);

        insertTime      = new java.sql.Time(calGenerate.getTime().getTime());
        insertStatement = connection.prepareStatement(INSERT_TIME);

        insertStatement.setTime(1, insertTime, calGenerate);

        iUpdateCount = insertStatement.executeUpdate();

        insertStatement.close();
        assertEquals(
            "Exactly one record with time data shoud have been inserted.",
            iUpdateCount,
            1);

        // Now select it back to be sure it is there
        PreparedStatement selectStatement = null;
        PreparedStatement deleteStatement = null;
        ResultSet         results         = null;
        java.sql.Time     retrievedTime;
        int               iDeletedCount = 0;
        java.sql.Time     selectTime;

        selectStatement = connection.prepareStatement(SELECT_TIME);

        // Set different date, since when we are dealing with just time it
        // shouldn't matter
        // fredt - but make sure the date is in the same daylight saving range as today !
        calGenerate.clear(Calendar.MILLISECOND);
        calGenerate.set(1970, 0, 1, 1, 2, 3);

        selectTime = new java.sql.Time(calGenerate.getTime().getTime());

        selectStatement.setTime(1, selectTime, calGenerate);

        results = selectStatement.executeQuery();

        // Get the date from the database
        assertTrue("The inserted time is not in the database.", results.next());

        retrievedTime = results.getTime(1, calGenerate);

        //
        deleteStatement = connection.prepareStatement(DELETE_TIME);

        deleteStatement.setTime(1, insertTime, calGenerate);

        iDeletedCount = deleteStatement.executeUpdate();

        assertEquals(
            "Exactly one record with time data shoud have been deleted.",
            iDeletedCount,
            1);

        // And now test the date
        assertNotNull(
            "The inserted time shouldn't be retrieved as null from the database",
            retrievedTime);

        // Ignore milliseconds when comparing dates
        String  selectString    = selectTime.toString();
        String  retrievedString = retrievedTime.toString();
        boolean result          = retrievedString.equals(selectString);

        assertTrue(
            "The time retrieved from database "
            + DateFormat.getDateTimeInstance().format(retrievedTime)
            + " is not the same as the inserted one "
            + DateFormat.getDateTimeInstance().format(insertTime),
            result);
    }

    public void testMergeBug() throws Exception {

        Connection connection = newConnection();
        Statement  st1        = connection.createStatement();

        st1.execute("drop table tmerge if exists cascade");
        st1.execute(
            "CREATE TABLE TMERGE ( OP NVARCHAR(10) PRIMARY KEY, DT TIMESTAMP WITH TIME ZONE )");
        st1.close();

        // NG group
        //java.util.Date now = new java.util.Date();
        //java.time.OffsetDateTime now = java.time.OffsetDateTime.now();
        // OK group
        java.sql.Timestamp now = new java.sql.Timestamp(new Date().getTime());

        //LocalDateTime now = LocalDateTime.now();

        System.out.println(
            "now(java) \t  =" + now + ", offset="
            + TimeZone.getDefault().getRawOffset() / (60 * 60 * 1000));

        PreparedStatement ps2 = connection.prepareStatement(
            "INSERT INTO TMERGE (OP, DT) VALUES (?, ?)");

        ps2.setString(1, "INSERT");
        ps2.setObject(2, now);
        ps2.execute();
        ps2.close();

        PreparedStatement st3 = connection.prepareStatement(
            "" + "MERGE INTO TMERGE USING (VALUES ?, ?) I (OP, DT) ON (TMERGE.OP = I.OP) "
            + "WHEN MATCHED THEN UPDATE SET TMERGE.DT = I.DT "
            + "WHEN NOT MATCHED THEN INSERT (OP, DT) VALUES (I.OP, I.DT) ");

        st3.setString(1, "MERGE");
        st3.setObject(2, now);
        st3.execute();
        st3.close();

        Statement st4 = connection.createStatement();
        ResultSet rs  = st4.executeQuery("SELECT * FROM TMERGE");

        print(rs);
        rs.close();
        st4.close();
        connection.close();
    }

    public static void print(ResultSet rs) throws SQLException {

        while (rs.next()) {
            int columnCount = rs.getMetaData().getColumnCount();

            for (int i = 1; i <= columnCount; i++) {
                System.out.print(rs.getMetaData().getColumnLabel(i));
                System.out.print("=");
                System.out.print(rs.getObject(i));
                System.out.print(i == columnCount
                                 ? "\r\n"
                                 : ",\t");
            }
        }
    }
}
