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
import org.jkiss.dbeaver.model.exec.jdbc.JDBCPreparedStatement;
import org.jkiss.dbeaver.model.exec.jdbc.JDBCResultSet;
import org.jkiss.dbeaver.model.exec.jdbc.JDBCSession;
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
            // Filter by table_name (always set) plus catalog/schema. Use
            // getCatalog()/getSchema() (resolved from the container) rather than
            // getCatalogName()/getSchemaName(): the latter are populated from JDBC
            // metadata only when isMergeEntities() is on (off by default), so they
            // are null in the normal hierarchical mode and would silently drop the
            // filter -- bleeding indexes of same-named tables across schemas.
            // Bind values via a PreparedStatement. TCS's CreatePreparedStatement
            // rejects '?' placeholders (DataFusion parser error) but accepts
            // dollar-style '$N' markers (verified against TCS via the Arrow Flight
            // SQL JDBC driver), so '$N' is used and numbered to match the present
            // clauses, avoiding any manual SQL-literal escaping. Exclude the primary
            // key: it is shown in the separate Primary Keys tab, and
            // GenericTableIndex has no "primary" flag, so listing it here would make
            // it indistinguishable from a secondary unique index.
            var catalog = getCatalog();
            var schema = getSchema();
            StringBuilder sql = new StringBuilder();
            sql.append("SELECT index_name, column_name, ordinal_position, is_unique, index_method");
            sql.append(" FROM system.index.indexes");
            int n = 1;
            sql.append(" WHERE table_name = $").append(n++);
            sql.append(" AND NOT is_primary");
            if (catalog != null) {
                sql.append(" AND catalog_name = $").append(n++);
            }
            if (schema != null) {
                sql.append(" AND schema_name = $").append(n++);
            }
            sql.append(" ORDER BY index_name, ordinal_position");
            try (JDBCPreparedStatement stmt = session.prepareStatement(sql.toString())) {
                int i = 1;
                stmt.setString(i++, getName());
                if (catalog != null) {
                    stmt.setString(i++, catalog.getName());
                }
                if (schema != null) {
                    stmt.setString(i++, schema.getName());
                }
                try (JDBCResultSet rs = stmt.executeQuery()) {
                    Map<String, GenericTableIndex> byName = new LinkedHashMap<>();
                    Map<String, List<GenericTableIndexColumn>> columnsByName = new LinkedHashMap<>();

                    while (rs.next()) {
                        String indexName = rs.getString(1);
                        String columnName = rs.getString(2);
                        int ordinal = rs.getInt(3);
                        boolean isUnique = rs.getBoolean(4);
                        String method = rs.getString(5);

                        GenericTableIndex index = byName.get(indexName);
                        if (index == null) {
                            index = new GenericTableIndex(
                                    this, !isUnique, null, 0, indexName, indexType(method), true);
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
            }
        } catch (SQLException e) {
            throw new DBCException("Failed to read TCS indexes", e);
        }

        indexes = result;
        return result;
    }

    private static final DBSIndexType INDEX_TYPE_TREE = new DBSIndexType("TREE", "tree");
    private static final DBSIndexType INDEX_TYPE_MINMAX = new DBSIndexType("MINMAX", "minmax");

    /**
     * Map a TCS {@code index_method} value (read from {@code system.index.indexes})
     * to a DBeaver {@link DBSIndexType}. {@code DBSIndexType} has no tree/minmax
     * constants, but its constructor is public, so dedicated instances are created
     * to surface the method in the Indexes tab's Type column.
     */
    private static DBSIndexType indexType(@Nullable String method) {
        if ("tree".equals(method)) {
            return INDEX_TYPE_TREE;
        }
        if ("minmax".equals(method)) {
            return INDEX_TYPE_MINMAX;
        }
        return DBSIndexType.OTHER;
    }

    @Nullable
    @Override
    public DBSObject refreshObject(@NotNull DBRProgressMonitor monitor) throws DBException {
        indexes = null;
        return super.refreshObject(monitor);
    }
}
