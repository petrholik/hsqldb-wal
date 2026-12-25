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

import org.hsqldb.persist.PersistentStore;

/**
 * Checks the nodes of an index: that each child points back to its parent and
 * that the balance of each node is right. PERFORM CHECK does not look at the
 * balance, but rows inserted later could damage a tree where it is wrong.
 */
public final class IndexTreeCheck {

    private IndexTreeCheck() {}

    /**
     * Returns the height of the tree, 0 for an empty one.
     */
    public static int check(PersistentStore store, Index index) {

        NodeAVL root = (NodeAVL) store.getAccessor(index);

        if (root == null) {
            return 0;
        }

        if (root.getParent(store) != null) {
            throw new AssertionError("the root has a parent");
        }

        return check(store, root);
    }

    private static int check(PersistentStore store, NodeAVL node) {

        int balance = node.getBalance(store);
        int left    = checkChild(store, node, node.getLeft(store));
        int right   = checkChild(store, node, node.getRight(store));

        if (balance != right - left || Math.abs(balance) > 1) {
            throw new AssertionError("node " + node.getPos() + " balance "
                                     + balance + " left height " + left
                                     + " right height " + right);
        }

        return Math.max(left, right) + 1;
    }

    private static int checkChild(PersistentStore store, NodeAVL node,
                                  NodeAVL child) {

        if (child == null) {
            return 0;
        }

        NodeAVL parent = child.getParent(store);

        if (parent == null || parent.getPos() != node.getPos()) {
            throw new AssertionError("node " + child.getPos()
                                     + " does not point to its parent "
                                     + node.getPos());
        }

        return check(store, child);
    }
}
