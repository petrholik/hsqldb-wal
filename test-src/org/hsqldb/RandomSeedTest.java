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
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Random;

import org.hsqldb.testbase.ForSubject;

/**
 * RAND(seed) starts a sequence of numbers that depends only on the seed.
 */
@ForSubject(Session.class)
public class RandomSeedTest extends WaitTestCase {

    private static final long[] SEEDS = {
        -1, 0, 1, 2, -2, 100, Integer.MAX_VALUE, Integer.MIN_VALUE,
        Long.MAX_VALUE, Long.MIN_VALUE
    };

    private static double next(Statement st, long seed) throws SQLException {

        // the literal of the smallest number is out of range
        ResultSet r = st.executeQuery("VALUES RAND(CAST('" + seed
                                      + "' AS BIGINT))");

        r.next();

        return r.getDouble(1);
    }

    protected void setUp() throws Exception {
        super.setUp();
        open("LOCKS");
    }

    /**
     * The first seed in a session, with calls without a seed before or after.
     */
    public void testFirstSeed() throws Exception {

        for (long seed : SEEDS) {
            for (int kind = 0; kind < 3; kind++) {
                Connection c      = connect();
                Statement  st     = c.createStatement();
                Random     random = new Random(seed);

                if (kind > 0) {
                    get(st, "VALUES RAND()");
                }

                for (int i = 0; i < 5; i++) {
                    assertEquals("seed " + seed + ", " + kind,
                                 random.nextDouble(), next(st, seed), 0);

                    // a call without a seed takes a number of the sequence
                    if (kind == 2) {
                        get(st, "VALUES RAND()");
                        random.nextDouble();
                    }
                }

                c.close();
            }
        }
    }

    /**
     * Another seed starts another sequence, the same seed continues.
     */
    public void testChangedSeed() throws Exception {

        Statement st = connect().createStatement();

        for (long first : SEEDS) {
            for (long second : SEEDS) {
                if (first == second) {
                    continue;
                }

                // starts the sequence in any case
                next(st, 5);

                for (long seed : new long[]{ first, second, first }) {
                    Random random = new Random(seed);

                    for (int i = 0; i < 3; i++) {
                        assertEquals(first + ", " + second,
                                     random.nextDouble(), next(st, seed), 0);
                    }
                }
            }
        }
    }

    /**
     * After a reset the same seed starts from the beginning.
     */
    public void testReset() throws Exception {

        Statement st = connect().createStatement();

        for (long seed : SEEDS) {
            for (int i = 0; i < 2; i++) {
                st.execute("ALTER SESSION RESET ALL");
                assertEquals(new Random(seed).nextDouble(), next(st, seed), 0);
            }
        }
    }

    /**
     * For each row of a query, with a parameter, and in two sessions.
     */
    public void testRows() throws Exception {

        for (long seed : SEEDS) {
            PreparedStatement[] statements = new PreparedStatement[2];
            Random              random     = new Random(seed);

            for (int i = 0; i < 2; i++) {
                statements[i] = connect().prepareStatement(
                    "SELECT RAND(CAST(? AS BIGINT)) FROM"
                    + " UNNEST(SEQUENCE_ARRAY(1, 5, 1))");

                statements[i].setLong(1, seed);
            }

            ResultSet[] results = { statements[0].executeQuery(),
                                    statements[1].executeQuery() };

            for (int i = 0; i < 5; i++) {
                double expected = random.nextDouble();

                for (ResultSet r : results) {
                    assertTrue(r.next());
                    assertEquals("seed " + seed, expected, r.getDouble(1), 0);
                }
            }

            for (PreparedStatement p : statements) {
                p.getConnection().close();
            }
        }

        assertEquals("null", get(s, "VALUES RAND(CAST(NULL AS INT))"));
    }
}
