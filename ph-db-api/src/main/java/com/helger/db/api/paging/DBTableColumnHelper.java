/*
 * Copyright (C) 2014-2026 Philip Helger (www.helger.com)
 * philip[at]helger[dot]com
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *         http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.helger.db.api.paging;

import java.util.Locale;
import java.util.Set;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import com.helger.annotation.Nonempty;
import com.helger.annotation.concurrent.Immutable;
import com.helger.base.enforce.ValueEnforcer;
import com.helger.base.string.StringHelper;
import com.helger.collection.commons.CommonsArrayList;
import com.helger.collection.commons.ICommonsList;
import com.helger.collection.paging.IPagingSpec;
import com.helger.collection.paging.TableColumnHelper;
import com.helger.db.api.EDatabaseSystemType;

/**
 * Helper class to turn the {@link IDBTableColumn}s of a domain object into the SQL clauses for
 * sorting, paging and searching. It is the SQL counterpart of the in-memory implementation in
 * {@link TableColumnHelper}.
 *
 * @author Philip Helger
 * @since 8.5.6
 */
@Immutable
public final class DBTableColumnHelper
{
  /**
   * The escape character used in the <code>LIKE</code> clauses. A backslash cannot be used, because
   * MySQL treats it as an escape character inside string literals as well.
   */
  public static final char LIKE_ESCAPE_CHAR = '!';

  /**
   * The number of leading characters of a LOB column that are used for sorting on databases that
   * cannot sort by a LOB column. Oracle limits a <code>VARCHAR2</code> in SQL to 4000 bytes, so
   * this fits even with 4 bytes per character.
   */
  public static final int LOB_SORT_LENGTH = 1000;

  private DBTableColumnHelper ()
  {}

  /**
   * Create the resolver from the logical field name of a sort field to the SQL column names. Only
   * sortable columns are resolved, everything else is rejected, so that a forged field name can
   * never reach the SQL statement.
   *
   * @param aColumns
   *        All available columns. May not be <code>null</code>.
   * @return Never <code>null</code>.
   */
  @NonNull
  public static IDBColumnNameResolver createColumnNameResolver (@NonNull final IDBTableColumn <?> [] aColumns)
  {
    ValueEnforcer.notNull (aColumns, "Columns");

    return sFieldName -> {
      for (final IDBTableColumn <?> aColumn : aColumns)
        if (aColumn.isSortable () && aColumn.getID ().equals (sFieldName))
          return aColumn.getAllSQLColumnNames ();
      return null;
    };
  }

  /**
   * Create the database specific SQL expression to sort by a LOB column. Oracle and DB2 cannot use
   * a LOB column in an <code>ORDER BY</code> clause, so only the first {@link #LOB_SORT_LENGTH}
   * characters are used there. All other databases sort by the column itself.
   *
   * @param eDBType
   *        The database system to create the expression for. May not be <code>null</code>.
   * @param sColumnName
   *        The name of the LOB column. May neither be <code>null</code> nor empty.
   * @return The SQL expression. Never <code>null</code>.
   */
  @NonNull
  public static String getLobSortExpression (@NonNull final EDatabaseSystemType eDBType,
                                             @NonNull @Nonempty final String sColumnName)
  {
    ValueEnforcer.notNull (eDBType, "DBType");
    ValueEnforcer.notEmpty (sColumnName, "ColumnName");

    return switch (eDBType)
    {
      case ORACLE -> "DBMS_LOB.SUBSTR(" + sColumnName + ", " + LOB_SORT_LENGTH + ", 1)";
      case DB2 -> "CAST(" + sColumnName + " AS VARCHAR(" + LOB_SORT_LENGTH + "))";
      default -> sColumnName;
    };
  }

  /**
   * Create the resolver from the logical field name of a sort field to the SQL column expressions.
   * Only sortable columns are resolved, everything else is rejected, so that a forged field name
   * can never reach the SQL statement. The provided LOB columns are resolved to a database specific
   * expression that can be sorted by.
   *
   * @param eDBType
   *        The database system to create the resolver for. May not be <code>null</code>.
   * @param aColumns
   *        All available columns. May not be <code>null</code>.
   * @param aLobColumnNames
   *        The SQL names of all columns that are LOB columns in at least one database system. May
   *        be <code>null</code>.
   * @return Never <code>null</code>.
   * @see #getLobSortExpression(EDatabaseSystemType, String)
   */
  @NonNull
  public static IDBColumnNameResolver createColumnNameResolver (@NonNull final EDatabaseSystemType eDBType,
                                                                @NonNull final IDBTableColumn <?> [] aColumns,
                                                                @Nullable final Set <String> aLobColumnNames)
  {
    ValueEnforcer.notNull (eDBType, "DBType");

    final IDBColumnNameResolver aResolver = createColumnNameResolver (aColumns);
    if (aLobColumnNames == null || aLobColumnNames.isEmpty ())
      return aResolver;

    return sFieldName -> {
      final ICommonsList <String> ret = aResolver.getAllSQLColumnNames (sFieldName);
      if (ret != null)
        ret.replaceAll (x -> aLobColumnNames.contains (x) ? getLobSortExpression (eDBType, x) : x);
      return ret;
    };
  }

  /**
   * Create the combined <code>ORDER BY</code> and paging clause for the provided paging
   * specification. If the specification contains no usable sort field - because none was requested
   * or because none could be resolved - the default order declared by the provided columns is used,
   * so that the created SQL always contains an <code>ORDER BY</code> clause. Without it a query
   * would return the rows of a page in an undefined order, and consecutive pages could overlap or
   * lose rows.
   *
   * @param eDBType
   *        The database system to create the clause for. May not be <code>null</code>.
   * @param aColumns
   *        All available columns. May not be <code>null</code>.
   * @param aPagingSpec
   *        The paging specification to be applied. May not be <code>null</code>.
   * @return The SQL clause, starting with a blank. Never <code>null</code> but maybe empty.
   * @see IDBTableColumn#getDefaultSortOrder()
   */
  @NonNull
  public static String getOrderByAndPagingClause (@NonNull final EDatabaseSystemType eDBType,
                                                  @NonNull final IDBTableColumn <?> [] aColumns,
                                                  @NonNull final IPagingSpec aPagingSpec)
  {
    return getOrderByAndPagingClause (eDBType, aColumns, aPagingSpec, null);
  }

  /**
   * Create the combined <code>ORDER BY</code> and paging clause for the provided paging
   * specification, for a table that contains LOB columns. See
   * {@link #getOrderByAndPagingClause(EDatabaseSystemType, IDBTableColumn[], IPagingSpec)} for the
   * details.
   *
   * @param eDBType
   *        The database system to create the clause for. May not be <code>null</code>.
   * @param aColumns
   *        All available columns. May not be <code>null</code>.
   * @param aPagingSpec
   *        The paging specification to be applied. May not be <code>null</code>.
   * @param aLobColumnNames
   *        The SQL names of all columns that are LOB columns in at least one database system. May
   *        be <code>null</code>.
   * @return The SQL clause, starting with a blank. Never <code>null</code> but maybe empty.
   */
  @NonNull
  public static String getOrderByAndPagingClause (@NonNull final EDatabaseSystemType eDBType,
                                                  @NonNull final IDBTableColumn <?> [] aColumns,
                                                  @NonNull final IPagingSpec aPagingSpec,
                                                  @Nullable final Set <String> aLobColumnNames)
  {
    ValueEnforcer.notNull (aColumns, "Columns");

    return DBPagingHelper.getOrderByAndPagingClause (eDBType,
                                                     aPagingSpec,
                                                     createColumnNameResolver (eDBType, aColumns, aLobColumnNames),
                                                     TableColumnHelper.getAllDefaultSortFields (aColumns));
  }

  /**
   * Escape the wildcard characters of a <code>LIKE</code> pattern, so that a search text containing
   * <code>%</code> or <code>_</code> is matched literally.
   *
   * @param sSearchText
   *        The search text as entered by the user. May not be <code>null</code>.
   * @return The escaped and lower cased search text, enclosed in <code>%</code>. Never
   *         <code>null</code>.
   * @see #LIKE_ESCAPE_CHAR
   */
  @NonNull
  public static String getLikePattern (@NonNull final String sSearchText)
  {
    final StringBuilder aSB = new StringBuilder (sSearchText.length () + 8).append ('%');
    for (final char c : sSearchText.toLowerCase (Locale.ROOT).toCharArray ())
    {
      if (c == LIKE_ESCAPE_CHAR || c == '%' || c == '_')
        aSB.append (LIKE_ESCAPE_CHAR);
      aSB.append (c);
    }
    return aSB.append ('%').toString ();
  }

  /**
   * Create the SQL condition that matches the provided search text against all searchable columns,
   * ignoring case. The search text is always passed as a prepared statement parameter - only the
   * column names come from the provided columns.
   *
   * @param aColumns
   *        All available columns. May not be <code>null</code>.
   * @param sSearchText
   *        The search text as entered by the user. May be <code>null</code> or empty in which case
   *        an empty condition is returned.
   * @return Never <code>null</code>.
   */
  @NonNull
  public static DBSearchCondition createSearchCondition (@NonNull final IDBTableColumn <?> [] aColumns,
                                                         @Nullable final String sSearchText)
  {
    ValueEnforcer.notNull (aColumns, "Columns");

    if (StringHelper.isEmpty (sSearchText))
      return DBSearchCondition.EMPTY;

    final String sLikePattern = getLikePattern (sSearchText);
    final ICommonsList <Object> aParams = new CommonsArrayList <> ();
    final StringBuilder aSB = new StringBuilder ();
    for (final IDBTableColumn <?> aColumn : aColumns)
      if (aColumn.isSearchable ())
      {
        final ICommonsList <String> aColumnNames = aColumn.getAllSQLColumnNames ();
        if (aColumnNames != null)
          for (final String sColumnName : aColumnNames)
          {
            if (aSB.length () > 0)
              aSB.append (" OR ");
            aSB.append ("LOWER(")
               .append (sColumnName)
               .append (") LIKE ? ESCAPE '")
               .append (LIKE_ESCAPE_CHAR)
               .append ('\'');
            aParams.add (sLikePattern);
          }
      }

    if (aSB.length () == 0)
      return DBSearchCondition.EMPTY;

    return new DBSearchCondition ("(" + aSB + ")", aParams);
  }
}
