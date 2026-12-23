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

import java.util.List;

import org.jspecify.annotations.NonNull;

import com.helger.annotation.concurrent.Immutable;
import com.helger.annotation.style.ReturnsMutableCopy;
import com.helger.base.enforce.ValueEnforcer;
import com.helger.base.tostring.ToStringGenerator;
import com.helger.collection.commons.CommonsArrayList;
import com.helger.collection.commons.ICommonsList;

/**
 * A single SQL search condition, consisting of the SQL fragment and the matching prepared statement
 * parameters.
 *
 * @author Philip Helger
 * @since 8.5.6
 * @see DBTableColumnHelper#createSearchCondition(IDBTableColumn[], String)
 */
@Immutable
public final class DBSearchCondition
{
  /** The empty condition that matches everything. */
  public static final DBSearchCondition EMPTY = new DBSearchCondition ("", new CommonsArrayList <> ());

  private final String m_sSQL;
  private final ICommonsList <Object> m_aParams;

  /**
   * Constructor.
   *
   * @param sSQL
   *        The SQL fragment. May not be <code>null</code> but may be empty. If it is not empty, it
   *        must be a self contained boolean expression.
   * @param aParams
   *        The prepared statement parameters, in the order of the placeholders of the SQL
   *        fragment. May not be <code>null</code>. The list is copied.
   */
  public DBSearchCondition (@NonNull final String sSQL, @NonNull final List <?> aParams)
  {
    ValueEnforcer.notNull (sSQL, "SQL");
    ValueEnforcer.notNull (aParams, "Params");
    m_sSQL = sSQL;
    m_aParams = new CommonsArrayList <> (aParams);
  }

  /**
   * @return The SQL fragment. Never <code>null</code> but empty if no searchable column exists. It
   *         is a self contained boolean expression enclosed in parentheses, so it can be combined
   *         with <code>AND</code> or used as a <code>WHERE</code> on its own.
   */
  @NonNull
  public String getSQL ()
  {
    return m_sSQL;
  }

  /**
   * @return The prepared statement parameters, in the order of the placeholders of the SQL
   *         fragment. Never <code>null</code> but maybe empty.
   */
  @NonNull
  @ReturnsMutableCopy
  public ICommonsList <Object> getAllParams ()
  {
    return m_aParams.getClone ();
  }

  public boolean isEmpty ()
  {
    return m_sSQL.isEmpty ();
  }

  public boolean isNotEmpty ()
  {
    return !m_sSQL.isEmpty ();
  }

  @Override
  public String toString ()
  {
    return new ToStringGenerator (null).append ("SQL", m_sSQL).append ("Params", m_aParams).getToString ();
  }
}
