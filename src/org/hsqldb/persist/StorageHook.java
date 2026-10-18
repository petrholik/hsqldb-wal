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


package org.hsqldb.persist;

import org.hsqldb.Database;
import org.hsqldb.lib.FileAccess;

/**
 * Test hook that sees all writes, syncs, renames and deletes of the files
 * of a database: the .properties, .script, .log, .data, .backup and .lobs
 * files. Tests use it to record the file operations and to simulate a power
 * loss. It is not used in production.<p>
 *
 * The hook applies to databases opened after it is set with set().
 *
 * @since 2.7.5
 */
public interface StorageHook {

    /**
     * Returns the FileAccess the database uses for its stream files and for
     * renaming and deleting files.
     */
    FileAccess wrap(Database database, FileAccess fileAccess);

    /**
     * Returns the random access file the database uses for the given file.
     */
    RandomAccessInterface wrap(
            Database database,
            String fileName,
            RandomAccessInterface file);

    /**
     * Sets the hook, null removes it.
     */
    static void set(StorageHook hook) {
        Holder.hook = hook;
    }

    static FileAccess apply(Database database, FileAccess fileAccess) {

        StorageHook hook = Holder.hook;

        return hook == null
               ? fileAccess
               : hook.wrap(database, fileAccess);
    }

    static RandomAccessInterface apply(
            Database database,
            String fileName,
            RandomAccessInterface file) {

        StorageHook hook = Holder.hook;

        return hook == null
               ? file
               : hook.wrap(database, fileName, file);
    }

    final class Holder {

        static volatile StorageHook hook;

        private Holder() {}
    }
}
