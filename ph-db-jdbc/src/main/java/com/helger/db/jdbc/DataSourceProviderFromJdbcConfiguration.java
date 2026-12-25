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
package com.helger.db.jdbc;

import java.io.Closeable;
import java.io.IOException;
import java.sql.SQLException;
import java.time.Duration;

import org.apache.commons.dbcp2.BasicDataSource;
import org.jspecify.annotations.NonNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.helger.db.api.config.IJdbcConfiguration;
import com.helger.db.api.config.IJdbcDataSourceConfiguration;
import com.helger.db.api.jdbc.JDBCHelper;

/**
 * Data source provider from {@link IJdbcConfiguration}.
 *
 * @author Philip Helger
 * @since 7.1.0
 */
public class DataSourceProviderFromJdbcConfiguration implements IHasDataSource, Closeable
{
  private static final Logger LOGGER = LoggerFactory.getLogger (DataSourceProviderFromJdbcConfiguration.class);

  private final BasicDataSource m_aDS;

  /**
   * Constructor creating a pooled data source from the provided JDBC configuration.
   *
   * @param aJdbcConfig
   *        The JDBC configuration to use. May not be <code>null</code>.
   */
  public DataSourceProviderFromJdbcConfiguration (@NonNull final IJdbcDataSourceConfiguration aJdbcConfig)
  {
    // build data source
    // This is usually only called once on startup and than the same
    // DataSource is reused during the entire lifetime
    m_aDS = new BasicDataSource ();
    m_aDS.setDriverClassName (aJdbcConfig.getJdbcDriver ());
    final String sUserName = aJdbcConfig.getJdbcUser ();
    if (sUserName != null)
      m_aDS.setUsername (sUserName);
    final String sPassword = aJdbcConfig.getJdbcPassword ();
    if (sPassword != null)
      m_aDS.setPassword (sPassword);
    m_aDS.setUrl (aJdbcConfig.getJdbcUrl ());

    // settings
    m_aDS.setDefaultAutoCommit (Boolean.FALSE);
    m_aDS.setPoolPreparedStatements (true);

    // Pooling config
    final int nMaxConnections = aJdbcConfig.getJdbcPoolingMaxConnections ();
    int nMinConnections = aJdbcConfig.getJdbcPoolingMinConnections ();
    // A negative max means "no limit"
    if (nMaxConnections >= 0)
      nMinConnections = Math.min (nMinConnections, nMaxConnections);
    // Always keep at least one connection
    nMinConnections = Math.max (nMinConnections, 1);
    m_aDS.setMaxTotal (nMaxConnections);
    m_aDS.setMaxWait (aJdbcConfig.getJdbcPoolingMaxWait ());
    m_aDS.setInitialSize (nMinConnections);
    m_aDS.setMinIdle (nMinConnections);
    m_aDS.setMaxIdle (nMaxConnections);

    final boolean bTestOnBorrow = aJdbcConfig.isJdbcPoolingTestOnBorrow ();
    m_aDS.setTestOnBorrow (bTestOnBorrow);

    final Duration aBetweenEvictionRuns = aJdbcConfig.getJdbcPoolingBetweenEvictionRuns ();
    if (!aBetweenEvictionRuns.isZero () && !aBetweenEvictionRuns.isNegative ())
    {
      // Makes no sense otherwise
      m_aDS.setTestWhileIdle (true);
      m_aDS.setDurationBetweenEvictionRuns (aBetweenEvictionRuns);
    }
    else
    {
      if (!bTestOnBorrow)
        LOGGER.warn ("Both 'test on borrow' and 'test while idle' are disabled. This could lead to connection issues.");
    }

    final Duration aMinEvictableIdle = aJdbcConfig.getJdbcPoolingMinEvictableIdle ();
    if (!aMinEvictableIdle.isZero () && !aMinEvictableIdle.isNegative ())
      m_aDS.setMinEvictableIdle (aMinEvictableIdle);
    final Duration aRemoveAbandonedTimeout = aJdbcConfig.getJdbcPoolingRemoveAbandonedTimeout ();
    if (!aRemoveAbandonedTimeout.isZero () && !aRemoveAbandonedTimeout.isNegative ())
    {
      m_aDS.setRemoveAbandonedOnBorrow (true);
      m_aDS.setRemoveAbandonedTimeout (aRemoveAbandonedTimeout);
    }
    final Duration aMaxLifetime = aJdbcConfig.getJdbcPoolingMaxLifetime ();
    if (!aMaxLifetime.isZero () && !aMaxLifetime.isNegative ())
      m_aDS.setMaxConn (aMaxLifetime);

    LOGGER.info ("DataSource created with max " +
                 nMaxConnections +
                 " connections to '" +
                 JDBCHelper.getMaskedConnectionString (aJdbcConfig.getJdbcUrl ()) +
                 "'");
  }

  @NonNull
  public BasicDataSource getDataSource ()
  {
    return m_aDS;
  }

  public void close () throws IOException
  {
    if (m_aDS != null && !m_aDS.isClosed ())
    {
      if (LOGGER.isDebugEnabled ())
        LOGGER.debug ("Now closing DataSource");

      try
      {
        m_aDS.close ();
        LOGGER.info ("Successfully closed DataSource");
      }
      catch (final SQLException ex)
      {
        throw new IllegalStateException ("Failed to close DataSource " + m_aDS, ex);
      }
    }
  }
}
