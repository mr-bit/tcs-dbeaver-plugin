/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.jkiss.dbeaver.ext.tarantool.tcs.model.plan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for {@link TcsSql}. This class is pure (no DBeaver runtime), so the
 * tests compile and run with JUnit alone -- no target platform required.
 */
public class TcsSqlTest {

    // ---- plain write statements ----

    @Test
    public void detectsInsert() {
        assertTrue(TcsSql.isWriteQuery("INSERT INTO t VALUES (1)"));
    }

    @Test
    public void detectsWriteKeywordCaseInsensitive() {
        assertTrue(TcsSql.isWriteQuery("  insert into t"));
        assertTrue(TcsSql.isWriteQuery("DELETE\nFROM t"));
        assertTrue(TcsSql.isWriteQuery("update t set a=1"));
        assertTrue(TcsSql.isWriteQuery("TRUNCATE TABLE t"));
        assertTrue(TcsSql.isWriteQuery("MERGE INTO t USING s ON t.id=s.id"));
    }

    @Test
    public void detectsDdlAsWrite() {
        // DDL mutates the schema, so EXPLAIN ANALYZE on it must trigger the
        // confirmation dialog just like DML.
        assertTrue(TcsSql.isWriteQuery("CREATE TABLE t (a int)"));
        assertTrue(TcsSql.isWriteQuery("CREATE INDEX SYNC i ON t(a)"));
        assertTrue(TcsSql.isWriteQuery("CREATE SCHEMA s"));
        assertTrue(TcsSql.isWriteQuery("ALTER TABLE t ADD COLUMN b int"));
        assertTrue(TcsSql.isWriteQuery("DROP TABLE t"));
        assertTrue(TcsSql.isWriteQuery("DROP INDEX i"));
        assertTrue(TcsSql.isWriteQuery("DROP SCHEMA s"));
        assertTrue(TcsSql.isWriteQuery("create table t (a int)"));
    }

    // ---- comments before the statement ----

    @Test
    public void detectsWriteAfterLineComment() {
        assertTrue(TcsSql.isWriteQuery("-- inline comment\nINSERT INTO t VALUES (1)"));
    }

    @Test
    public void detectsWriteAfterBlockComment() {
        assertTrue(TcsSql.isWriteQuery("/* c */ INSERT INTO t VALUES (1)"));
        assertTrue(TcsSql.isWriteQuery("/* multi\n line\n */ DELETE FROM t"));
    }

    @Test
    public void onlyCommentIsNotAWrite() {
        assertFalse(TcsSql.isWriteQuery("-- just a comment, no statement"));
        assertFalse(TcsSql.isWriteQuery("/* dangling unclosed"));
    }

    // ---- read statements ----

    @Test
    public void selectIsNotAWrite() {
        assertFalse(TcsSql.isWriteQuery("SELECT 1"));
        assertFalse(TcsSql.isWriteQuery("  SELECT * FROM t WHERE x = 'INSERT'"));
    }

    @Test
    public void emptyOrBlankIsNotAWrite() {
        assertFalse(TcsSql.isWriteQuery(""));
        assertFalse(TcsSql.isWriteQuery("   "));
        assertFalse(TcsSql.isWriteQuery(null));
    }

    // ---- leading parentheses ----

    @Test
    public void leadingParensDoNotHideStatement() {
        assertFalse(TcsSql.isWriteQuery("(SELECT 1)"));
        assertTrue(TcsSql.isWriteQuery("(INSERT INTO t VALUES (1))"));
    }

    // ---- CTE: WITH ... <main statement> ----

    @Test
    public void cteEndingInSelectIsNotAWrite() {
        assertFalse(TcsSql.isWriteQuery(
                "WITH x AS (SELECT 1) SELECT * FROM x"));
    }

    @Test
    public void cteEndingInInsertIsAWrite() {
        assertTrue(TcsSql.isWriteQuery(
                "WITH x AS (SELECT 1) INSERT INTO t SELECT * FROM x"));
    }

    @Test
    public void cteEndingInUpdateOrDeleteIsAWrite() {
        assertTrue(TcsSql.isWriteQuery(
                "WITH x AS (SELECT 1) UPDATE t SET a = 1"));
        assertTrue(TcsSql.isWriteQuery(
                "WITH x AS (SELECT 1) DELETE FROM t"));
    }

    @Test
    public void multipleCtesEndingInInsertIsAWrite() {
        assertTrue(TcsSql.isWriteQuery(
                "WITH x AS (SELECT 1), y AS (SELECT 2) INSERT INTO t SELECT 1"));
    }

    @Test
    public void recursiveCteEndingInInsertIsAWrite() {
        assertTrue(TcsSql.isWriteQuery(
                "WITH RECURSIVE r AS (SELECT 1) INSERT INTO t SELECT * FROM r"));
    }

    @Test
    public void nestedParensInCteDoNotFalsePositive() {
        // INSERT is nested inside the CTE definition (depth > 0), so the main
        // statement (SELECT) is a read.
        assertFalse(TcsSql.isWriteQuery(
                "WITH x AS (SELECT * FROM (INSERT INTO t VALUES (1))) SELECT 1"));
    }
}
