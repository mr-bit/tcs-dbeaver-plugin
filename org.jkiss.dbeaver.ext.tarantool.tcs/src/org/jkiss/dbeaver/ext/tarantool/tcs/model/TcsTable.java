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

package org.jkiss.dbeaver.ext.tarantool.tcs.model;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;
import org.jkiss.dbeaver.DBException;
import org.jkiss.dbeaver.ext.generic.model.GenericStructContainer;
import org.jkiss.dbeaver.ext.generic.model.GenericTable;
import org.jkiss.dbeaver.ext.generic.model.GenericTableColumn;
import org.jkiss.dbeaver.ext.generic.model.GenericTableIndex;
import org.jkiss.dbeaver.ext.generic.model.GenericTableIndexColumn;
import org.jkiss.dbeaver.model.DBUtils;
import org.jkiss.dbeaver.model.exec.DBCException;
import org.jkiss.dbeaver.model.exec.jdbc.JDBCResultSet;
import org.jkiss.dbeaver.model.exec.jdbc.JDBCSession;
import org.jkiss.dbeaver.model.exec.jdbc.JDBCStatement;
import org.jkiss.dbeaver.model.runtime.DBRProgressMonitor;
import org.jkiss.dbeaver.model.struct.DBSObject;
import org.jkiss.dbeaver.model.struct.rdb.DBSIndexType;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * TCS table. Overrides index loading because Arrow Flight SQL has no
 * {@code getIndexInfo} support (the JDBC driver returns an empty result set).
 *
 * <p>Reads indexes from the TCS {@code system.index.indexes} SQL table, which
 * provides index name, columns, uniqueness, primary-key flag, droppability,
 * and method for every index.</p>
 */
public class TcsTable extends GenericTable {

    /** Cached indexes (cleared on refresh). */
    private List<GenericTableIndex> indexes;

    public TcsTable(
            @NotNull GenericStructContainer container,
            @Nullable String tableName,
            @Nullable String tableType,
            @Nullable JDBCResultSet dbResult
    ) {
        super(container, tableName, tableType, dbResult);
    }

    @NotNull
    @Override
    public Collection<? extends GenericTableIndex> getIndexes(@NotNull DBRProgressMonitor monitor)
            throws DBException {
        if (!getDataSource().getInfo().supportsIndexes()) {
            return null;
        }
        if (indexes != null) {
            return indexes;
        }

        List<GenericTableIndex> result = new ArrayList<>();
        try (JDBCSession session = DBUtils.openMetaSession(monitor, this, "Load TCS indexes")) {
            // getCatalogName()/getSchemaName() can be null for TCS (DBeaver generic
            // doesn't always populate them), so filter by table_name (always set) and
            // add catalog/schema only when available.
            StringBuilder sql = new StringBuilder();
            sql.append("SELECT index_name, column_name, ordinal_position, is_unique");
            sql.append(" FROM system.index.indexes");
            sql.append(" WHERE table_name = ").append(sqlStr(getName()));
            if (getCatalogName() != null) {
                sql.append(" AND catalog_name = ").append(sqlStr(getCatalogName()));
            }
            if (getSchemaName() != null) {
                sql.append(" AND schema_name = ").append(sqlStr(getSchemaName()));
            }
            sql.append(" ORDER BY index_name, ordinal_position");
            try (JDBCStatement stmt = session.createStatement();
                 JDBCResultSet rs = stmt.executeQuery(sql.toString())) {
                Map<String, GenericTableIndex> byName = new LinkedHashMap<>();
                Map<String, List<GenericTableIndexColumn>> columnsByName = new LinkedHashMap<>();

                while (rs.next()) {
                    String indexName = rs.getString(1);
                    String columnName = rs.getString(2);
                    int ordinal = rs.getInt(3);
                    boolean isUnique = rs.getBoolean(4);

                    GenericTableIndex index = byName.get(indexName);
                    if (index == null) {
                        index = new GenericTableIndex(
                                this, !isUnique, null, 0, indexName, DBSIndexType.OTHER, true);
                        byName.put(indexName, index);
                        columnsByName.put(indexName, new ArrayList<>());
                    }
                    if (columnName != null) {
                        GenericTableColumn column = getAttribute(monitor, columnName);
                        if (column != null) {
                            columnsByName.get(indexName).add(
                                    new GenericTableIndexColumn(index, column, ordinal, true));
                        }
                    }
                }

                for (Map.Entry<String, GenericTableIndex> e : byName.entrySet()) {
                    e.getValue().setColumns(columnsByName.get(e.getKey()));
                    result.add(e.getValue());
                }
            }
        } catch (SQLException e) {
            throw new DBCException("Failed to read TCS indexes", e);
        }

        indexes = result;
        return result;
    }

    /**
     * Quote a string literal for SQL (null → NULL). Manual escaping is used
     * because the values come from JDBC metadata (server-trusted identifiers),
     * not user input, and the Arrow Flight SQL driver may not support
     * PreparedStatement for system catalog tables.
     */
    private static String sqlStr(String value) {
        return value == null ? "NULL" : "'" + value.replace("'", "''") + "'";
    }

    @Nullable
    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        indexes = null;
        return super.refreshObject(monitor);
    }
}
