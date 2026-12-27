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
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Calendar;
import java.util.SimpleTimeZone;
import java.util.TimeZone;

import org.hsqldb.testbase.ForSubject;
import org.hsqldb.types.HsqlDateTime;

import junit.framework.TestCase;

/**
 * The offset of the database time zone is that of the current moment, not of
 * the moment when the program was started.
 */
@ForSubject(HsqlDateTime.class)
public class DatabaseTimeZoneTest extends TestCase {

    private static int number;

    /** Returns a zone at one hour in which the summer time is now or not. */
    private static TimeZone getZone(boolean isSummer) {

        Calendar now   = Calendar.getInstance(TimeZone.getTimeZone("GMT"));
        int      month = now.get(Calendar.MONTH);

        // three months from the last or in half a year
        int start = isSummer
                    ? (month + 11) % 12
                    : (month + 5) % 12;

        return new SimpleTimeZone(3600000, "Test/Zone" + isSummer, start, 1, 0,
                                  0, (start + 3) % 12, 1, 0, 0);
    }

    private static String get(Connection c, String sql) throws SQLException {

        try (Statement s = c.createStatement()) {
            return WaitTestCase.get(s, sql);
        }
    }

    private static void check(TimeZone zone, String expected)
            throws SQLException {

        String url = "jdbc:hsqldb:mem:databasezone" + number++;

        TimeZone.setDefault(zone);

        try (Connection c = DriverManager.getConnection(url, "SA", "")) {
            String message = zone.getID();

            // a new session has the same zone
            assertEquals(message, expected,
                         get(c, "VALUES SESSION_TIMEZONE()"));
            assertEquals(message, expected,
                         get(c, "VALUES DATABASE_TIMEZONE()"));

            // and keeps it
            get(c, "VALUES CURRENT_TIMESTAMP");
            assertEquals(message, expected,
                         get(c, "VALUES DATABASE_TIMEZONE()"));

            try (Statement s = c.createStatement()) {
                s.execute("SET TIME ZONE INTERVAL '-3:00' HOUR TO MINUTE");
            }

            assertEquals(message, "-3:00", get(c, "VALUES TIMEZONE()"));
            assertEquals(message, expected,
                         get(c, "VALUES DATABASE_TIMEZONE()"));

            try (Statement s = c.createStatement()) {
                s.execute("SET DATABASE SQL SYNTAX ORA TRUE");
            }

            assertEquals(message, expected, get(c, "VALUES DBTIMEZONE"));
        }
    }

    public void testZones() throws Exception {

        TimeZone previous = TimeZone.getDefault();

        try {
            for (int i = 0; i < 2; i++) {
                check(getZone(false), "1:00");
                check(getZone(true), "2:00");
                check(TimeZone.getTimeZone("Asia/Tokyo"), "9:00");
                check(TimeZone.getTimeZone("Asia/Kolkata"), "5:30");
                check(TimeZone.getTimeZone("America/Caracas"), "-4:00");
                check(TimeZone.getTimeZone("GMT"), "0:00");
            }
        } finally {
            TimeZone.setDefault(previous);
        }
    }
}
