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

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.Comparator;
import java.util.function.Function;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.junit.Test;

import com.helger.base.compare.ESortOrder;
import com.helger.collection.commons.CommonsArrayList;
import com.helger.collection.commons.CommonsHashSet;
import com.helger.collection.commons.ICommonsList;
import com.helger.collection.paging.PagingSpec;
import com.helger.collection.paging.SortField;
import com.helger.collection.paging.TableColumnHelper;
import com.helger.db.api.EDatabaseSystemType;

/**
 * Test class for class {@link DBTableColumnHelper}.
 *
 * @author Philip Helger
 */
public final class DBTableColumnHelperTest
{
  /**
   * The columns of a mock domain object that is a plain String.
   *
   * @author Philip Helger
   */
  private enum EMockColumn implements IDBTableColumn <String>
  {
    /** Two SQL columns, searchable, sortable and the default order */
    ID ("id",
        Function.identity (),
        TableColumnHelper.createComparator (Function.identity ()),
        ESortOrder.ASCENDING,
        "t.idScheme",
        "t.idValue"),
    /** Searchable and sortable */
    NAME ("name", Function.identity (), TableColumnHelper.createComparator (Function.identity ()), null, "t.name"),
    /** A LOB column, sortable but not searchable */
    DATA ("data", null, TableColumnHelper.createComparator (Function.identity ()), null, "t.data"),
    /** Searchable but not sortable */
    NOTE ("note", Function.identity (), null, null, "t.note"),
    /** No SQL representation at all */
    VIRTUAL ("virtual", Function.identity (), TableColumnHelper.createComparator (Function.identity ()), null);

    private final String m_sID;
    private final Function <String, String> m_aSearchValueProvider;
    private final Comparator <String> m_aComparator;
    private final ESortOrder m_eDefaultSortOrder;
    private final String [] m_aSQLColumnNames;

    EMockColumn (@NonNull final String sID,
                 @Nullable final Function <String, String> aSearchValueProvider,
                 @Nullable final Comparator <String> aComparator,
                 @Nullable final ESortOrder eDefaultSortOrder,
                 @NonNull final String... aSQLColumnNames)
    {
      m_sID = sID;
      m_aSearchValueProvider = aSearchValueProvider;
      m_aComparator = aComparator;
      m_eDefaultSortOrder = eDefaultSortOrder;
      m_aSQLColumnNames = aSQLColumnNames;
    }

    @NonNull
    public String getID ()
    {
      return m_sID;
    }

    @Nullable
    public Function <String, String> getSearchValueProvider ()
    {
      return m_aSearchValueProvider;
    }

    @Nullable
    public Comparator <String> getComparator ()
    {
      return m_aComparator;
    }

    @Nullable
    public ESortOrder getDefaultSortOrder ()
    {
      return m_eDefaultSortOrder;
    }

    @Nullable
    public ICommonsList <String> getAllSQLColumnNames ()
    {
      return m_aSQLColumnNames.length == 0 ? null : new CommonsArrayList <> (m_aSQLColumnNames);
    }
  }

  @Test
  public void testColumnNameResolver ()
  {
    final IDBColumnNameResolver aResolver = DBTableColumnHelper.createColumnNameResolver (EMockColumn.values ());

    // A logical column that consists of two SQL columns
    assertEquals (new CommonsArrayList <> ("t.idScheme", "t.idValue"), aResolver.getAllSQLColumnNames ("id"));
    assertEquals (new CommonsArrayList <> ("t.name"), aResolver.getAllSQLColumnNames ("name"));

    // Not sortable
    assertNull (aResolver.getAllSQLColumnNames ("note"));

    // A forged field name must never resolve
    assertNull (aResolver.getAllSQLColumnNames ("t.name"));
    assertNull (aResolver.getAllSQLColumnNames ("1; DROP TABLE t"));
    assertNull (aResolver.getAllSQLColumnNames ("unknown"));
  }

  @Test
  public void testOrderByAlwaysPresent ()
  {
    // No sort field requested - the default order is used
    assertEquals (" ORDER BY t.idScheme ASC, t.idValue ASC LIMIT 25 OFFSET 0",
                  DBTableColumnHelper.getOrderByAndPagingClause (EDatabaseSystemType.MYSQL,
                                                                 EMockColumn.values (),
                                                                 new PagingSpec (0, 25)));

    // Unknown and non-sortable fields are ignored, so the default order is used
    assertEquals (" ORDER BY t.idScheme ASC, t.idValue ASC LIMIT 25 OFFSET 50",
                  DBTableColumnHelper.getOrderByAndPagingClause (EDatabaseSystemType.MYSQL,
                                                                 EMockColumn.values (),
                                                                 new PagingSpec (50,
                                                                                 25,
                                                                                 SortField.ascending ("no-such-field"),
                                                                                 SortField.ascending ("note"))));

    // An explicitly requested order wins over the default
    assertEquals (" ORDER BY t.name DESC OFFSET 0 ROWS FETCH NEXT 25 ROWS ONLY",
                  DBTableColumnHelper.getOrderByAndPagingClause (EDatabaseSystemType.POSTGRESQL,
                                                                 EMockColumn.values (),
                                                                 new PagingSpec (0, 25, SortField.descending ("name"))));

    // Even without any paging an order is created
    assertEquals (" ORDER BY t.idScheme ASC, t.idValue ASC",
                  DBTableColumnHelper.getOrderByAndPagingClause (EDatabaseSystemType.MYSQL,
                                                                 EMockColumn.values (),
                                                                 PagingSpec.UNLIMITED));
  }

  @Test
  public void testLobSortExpression ()
  {
    // Oracle and DB2 cannot sort by a CLOB column
    assertEquals ("DBMS_LOB.SUBSTR(t.data, 1000, 1)",
                  DBTableColumnHelper.getLobSortExpression (EDatabaseSystemType.ORACLE, "t.data"));
    assertEquals ("CAST(t.data AS VARCHAR(1000))",
                  DBTableColumnHelper.getLobSortExpression (EDatabaseSystemType.DB2, "t.data"));
    assertEquals ("t.data", DBTableColumnHelper.getLobSortExpression (EDatabaseSystemType.MYSQL, "t.data"));
    assertEquals ("t.data", DBTableColumnHelper.getLobSortExpression (EDatabaseSystemType.POSTGRESQL, "t.data"));
    assertEquals ("t.data", DBTableColumnHelper.getLobSortExpression (EDatabaseSystemType.SQLSERVER, "t.data"));
  }

  @Test
  public void testOrderByLobColumn ()
  {
    final CommonsHashSet <String> aLobColumnNames = new CommonsHashSet <> ("t.data");

    // Only the LOB column is changed
    assertEquals (" ORDER BY DBMS_LOB.SUBSTR(t.data, 1000, 1) DESC OFFSET 0 ROWS FETCH NEXT 25 ROWS ONLY",
                  DBTableColumnHelper.getOrderByAndPagingClause (EDatabaseSystemType.ORACLE,
                                                                 EMockColumn.values (),
                                                                 new PagingSpec (0, 25, SortField.descending ("data")),
                                                                 aLobColumnNames));
    assertEquals (" ORDER BY t.name ASC OFFSET 0 ROWS FETCH NEXT 25 ROWS ONLY",
                  DBTableColumnHelper.getOrderByAndPagingClause (EDatabaseSystemType.ORACLE,
                                                                 EMockColumn.values (),
                                                                 new PagingSpec (0, 25, SortField.ascending ("name")),
                                                                 aLobColumnNames));
    assertEquals (" ORDER BY t.data ASC LIMIT 25 OFFSET 0",
                  DBTableColumnHelper.getOrderByAndPagingClause (EDatabaseSystemType.MYSQL,
                                                                 EMockColumn.values (),
                                                                 new PagingSpec (0, 25, SortField.ascending ("data")),
                                                                 aLobColumnNames));
  }

  @Test
  public void testSearchConditionEmpty ()
  {
    assertSame (DBSearchCondition.EMPTY, DBTableColumnHelper.createSearchCondition (EMockColumn.values (), null));
    assertSame (DBSearchCondition.EMPTY, DBTableColumnHelper.createSearchCondition (EMockColumn.values (), ""));
    assertTrue (DBSearchCondition.EMPTY.isEmpty ());
    assertFalse (DBSearchCondition.EMPTY.isNotEmpty ());
    assertTrue (DBSearchCondition.EMPTY.getAllParams ().isEmpty ());

    // No searchable column with an SQL representation
    assertSame (DBSearchCondition.EMPTY,
                DBTableColumnHelper.createSearchCondition (new EMockColumn [] { EMockColumn.DATA,
                                                                                EMockColumn.VIRTUAL },
                                                           "x"));
  }

  @Test
  public void testSearchCondition ()
  {
    final DBSearchCondition aSC = DBTableColumnHelper.createSearchCondition (EMockColumn.values (), "Ab");
    assertTrue (aSC.isNotEmpty ());
    // The LOB column is not searchable, the virtual column has no SQL column
    assertEquals ("(LOWER(t.idScheme) LIKE ? ESCAPE '!'" +
                  " OR LOWER(t.idValue) LIKE ? ESCAPE '!'" +
                  " OR LOWER(t.name) LIKE ? ESCAPE '!'" +
                  " OR LOWER(t.note) LIKE ? ESCAPE '!')",
                  aSC.getSQL ());
    assertEquals (new CommonsArrayList <> ("%ab%", "%ab%", "%ab%", "%ab%"), aSC.getAllParams ());
  }

  @Test
  public void testLikePatternEscaping ()
  {
    // The search text is lower cased and enclosed in wildcards
    assertEquals ("%abc%", DBTableColumnHelper.getLikePattern ("AbC"));

    // LIKE wildcards in the search text must be matched literally
    assertEquals ("%100!% of a!_b%", DBTableColumnHelper.getLikePattern ("100% of a_b"));

    // The escape character itself must be escaped
    assertEquals ("%a!!b%", DBTableColumnHelper.getLikePattern ("a!b"));

    // Empty search text
    assertEquals ("%%", DBTableColumnHelper.getLikePattern (""));
  }
}
