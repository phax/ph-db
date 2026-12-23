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

import org.jspecify.annotations.Nullable;

import com.helger.annotation.style.ReturnsMutableCopy;
import com.helger.collection.commons.ICommonsList;
import com.helger.collection.paging.ITableColumn;

/**
 * Adds the mapping onto the SQL columns of a database table to an {@link ITableColumn}. It ties the
 * column shown in the UI to the SQL column and to an in-memory comparator, so that these cannot
 * drift apart. It is usually implemented as an enum per domain object.
 *
 * @author Philip Helger
 * @param <DATATYPE>
 *        The domain object type this column belongs to
 * @since 8.5.6
 * @see DBTableColumnHelper
 */
public interface IDBTableColumn <DATATYPE> extends ITableColumn <DATATYPE>
{
  /**
   * @return The SQL column names this column maps to, in the order of precedence. May be
   *         <code>null</code> or empty if this column has no representation in the database. A
   *         logical column may map to more than one SQL column, because e.g. a participant
   *         identifier may be stored as a scheme and a value column.<br>
   *         The returned names end up in the SQL statement verbatim, so they must be hard coded in
   *         the application.
   */
  @Nullable
  @ReturnsMutableCopy
  ICommonsList <String> getAllSQLColumnNames ();
}
