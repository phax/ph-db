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
package com.helger.db.api.config;

import java.time.Duration;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import com.helger.annotation.CheckForSigned;
import com.helger.annotation.concurrent.NotThreadSafe;
import com.helger.base.CGlobal;
import com.helger.base.builder.IBuilder;
import com.helger.base.enforce.ValueEnforcer;
import com.helger.base.tostring.ToStringGenerator;

/**
 * Default implementation of {@link IJdbcConfiguration}.
 *
 * @author Philip Helger
 * @since 7.1.0
 */
public class JdbcConfiguration implements IJdbcConfiguration
{
  public static final boolean DEFAULT_EXECUTION_TIME_WARNING_ENABLED = true;
  @Deprecated (forRemoval = true, since = "8.3.0")
  public static final long DEFAULT_EXECUTION_DURATION_WARN_MS = CGlobal.MILLISECONDS_PER_SECOND;
  public static final Duration DEFAULT_EXECUTION_TIME_WARNING_DURATION = Duration.ofMillis (DEFAULT_EXECUTION_DURATION_WARN_MS);

  public static final boolean DEFAULT_DEBUG_CONNECTIONS = false;
  public static final boolean DEFAULT_DEBUG_TRANSACTIONS = false;
  public static final boolean DEFAULT_DEBUG_SQL_STATEMENTS = false;

  public static final int DEFAULT_POOLING_MIN_CONNECTIONS = 4;
  public static final int DEFAULT_POOLING_MAX_CONNECTIONS = 8;
  @Deprecated (forRemoval = true, since = "8.3.0")
  public static final long DEFAULT_POOLING_MAX_WAIT_MILLIS = 10_000L;
  public static final Duration DEFAULT_POOLING_MAX_WAIT_DURATION = Duration.ofMillis (DEFAULT_POOLING_MAX_WAIT_MILLIS);
  @Deprecated (forRemoval = true, since = "8.3.0")
  public static final long DEFAULT_POOLING_BETWEEN_EVICTION_RUNS_MILLIS = 300_000L;
  public static final Duration DEFAULT_POOLING_BETWEEN_EVICTION_RUNS_DURATION = Duration.ofMillis (DEFAULT_POOLING_BETWEEN_EVICTION_RUNS_MILLIS);
  @Deprecated (forRemoval = true, since = "8.3.0")
  public static final long DEFAULT_POOLING_MIN_EVICTABLE_IDLE_MILLIS = 1_800_000L;
  public static final Duration DEFAULT_POOLING_MIN_EVICTABLE_IDLE_DURATION = Duration.ofMillis (DEFAULT_POOLING_MIN_EVICTABLE_IDLE_MILLIS);
  @Deprecated (forRemoval = true, since = "8.3.0")
  public static final long DEFAULT_POOLING_REMOVE_ABANDONED_TIMEOUT_MILLIS = 300_000L;
  public static final Duration DEFAULT_POOLING_REMOVE_ABANDONED_DURATION = Duration.ofMillis (DEFAULT_POOLING_REMOVE_ABANDONED_TIMEOUT_MILLIS);
  /** By default there is no maximum lifetime of a pooled connection */
  public static final Duration DEFAULT_POOLING_MAX_LIFETIME_DURATION = Duration.ZERO;
  public static final boolean DEFAULT_JDBC_POOLING_TEST_ON_BORROW = false;

  private final String m_sDatabaseType;
  private final String m_sJdbcDriver;
  private final String m_sJdbcUrl;
  private final String m_sJdbcUser;
  private final String m_sJdbcPassword;
  private final String m_sJdbcSchema;

  private final boolean m_bExecutionTimeWarningEnabled;
  private final Duration m_aExecutionTimeWarning;

  private final boolean m_bDebugConnections;
  private final boolean m_bDebugTransactions;
  private final boolean m_bDebugSQL;

  private final int m_nPoolingMinConnections;
  private final int m_nPoolingMaxConnections;
  private final Duration m_aPoolingMaxWait;
  private final Duration m_aPoolingBetweenEvictionRuns;
  private final Duration m_aPoolingMinEvictableIdle;
  private final Duration m_aPoolingRemoveAbandonedTimeout;
  private final Duration m_aPoolingMaxLifetime;
  private final boolean m_bPoolingTestOnBorrow;

  /*
   * Constructor. Only to be used by the builder.
   * @since 8.5.6
   */
  private JdbcConfiguration (@Nullable final String sDatabaseType,
                             @Nullable final String sJdbcDriver,
                             @Nullable final String sJdbcUrl,
                             @Nullable final String sJdbcUser,
                             @Nullable final String sJdbcPassword,
                             @Nullable final String sJdbcSchema,
                             final boolean bExecutionTimeWarningEnabled,
                             @NonNull final Duration aExecutionTimeWarning,
                             final boolean bDebugConnections,
                             final boolean bDebugTransactions,
                             final boolean bDebugSQL,
                             final int nPoolingMinConnections,
                             final int nPoolingMaxConnections,
                             @NonNull final Duration aPoolingMaxWait,
                             @NonNull final Duration aPoolingBetweenEvictionRuns,
                             @NonNull final Duration aPoolingMinEvictableIdle,
                             @NonNull final Duration aPoolingRemoveAbandonedTimeout,
                             @NonNull final Duration aPoolingMaxLifetime,
                             final boolean bPoolingTestOnBorrow)
  {
    ValueEnforcer.notNull (aExecutionTimeWarning, "ExecutionTimeWarning");
    ValueEnforcer.notNull (aPoolingMaxWait, "PoolingMaxWait");
    ValueEnforcer.notNull (aPoolingBetweenEvictionRuns, "PoolingBetweenEvictionRuns");
    ValueEnforcer.notNull (aPoolingMinEvictableIdle, "PoolingMinEvictableIdle");
    ValueEnforcer.notNull (aPoolingRemoveAbandonedTimeout, "PoolingRemoveAbandonedTimeout");
    ValueEnforcer.notNull (aPoolingMaxLifetime, "PoolingMaxLifetime");

    m_sDatabaseType = sDatabaseType;
    m_sJdbcDriver = sJdbcDriver;
    m_sJdbcUrl = sJdbcUrl;
    m_sJdbcUser = sJdbcUser;
    m_sJdbcPassword = sJdbcPassword;
    m_sJdbcSchema = sJdbcSchema;

    m_bExecutionTimeWarningEnabled = bExecutionTimeWarningEnabled;
    m_aExecutionTimeWarning = aExecutionTimeWarning;

    m_bDebugConnections = bDebugConnections;
    m_bDebugTransactions = bDebugTransactions;
    m_bDebugSQL = bDebugSQL;

    m_nPoolingMinConnections = nPoolingMinConnections;
    m_nPoolingMaxConnections = nPoolingMaxConnections;
    m_aPoolingMaxWait = aPoolingMaxWait;
    m_aPoolingBetweenEvictionRuns = aPoolingBetweenEvictionRuns;
    m_aPoolingMinEvictableIdle = aPoolingMinEvictableIdle;
    m_aPoolingRemoveAbandonedTimeout = aPoolingRemoveAbandonedTimeout;
    m_aPoolingMaxLifetime = aPoolingMaxLifetime;
    m_bPoolingTestOnBorrow = bPoolingTestOnBorrow;
  }

  /*
   * Constructor without a maximum lifetime of pooled connections.
   * @since 8.5.1
   * @deprecated Since 8.5.6; use {@link #builder()} instead.
   */
  @Deprecated (forRemoval = true, since = "8.5.6")
  public JdbcConfiguration (@Nullable final String sDatabaseType,
                            @Nullable final String sJdbcDriver,
                            @Nullable final String sJdbcUrl,
                            @Nullable final String sJdbcUser,
                            @Nullable final String sJdbcPassword,
                            @Nullable final String sJdbcSchema,
                            final boolean bExecutionTimeWarningEnabled,
                            @NonNull final Duration aExecutionTimeWarning,
                            final boolean bDebugConnections,
                            final boolean bDebugTransactions,
                            final boolean bDebugSQL,
                            final int nPoolingMinConnections,
                            final int nPoolingMaxConnections,
                            @NonNull final Duration aPoolingMaxWait,
                            @NonNull final Duration aPoolingBetweenEvictionRuns,
                            @NonNull final Duration aPoolingMinEvictableIdle,
                            @NonNull final Duration aPoolingRemoveAbandonedTimeout,
                            final boolean bPoolingTestOnBorrow)
  {
    this (sDatabaseType,
          sJdbcDriver,
          sJdbcUrl,
          sJdbcUser,
          sJdbcPassword,
          sJdbcSchema,
          bExecutionTimeWarningEnabled,
          aExecutionTimeWarning,
          bDebugConnections,
          bDebugTransactions,
          bDebugSQL,
          nPoolingMinConnections,
          nPoolingMaxConnections,
          aPoolingMaxWait,
          aPoolingBetweenEvictionRuns,
          aPoolingMinEvictableIdle,
          aPoolingRemoveAbandonedTimeout,
          DEFAULT_POOLING_MAX_LIFETIME_DURATION,
          bPoolingTestOnBorrow);
  }

  /*
   * Constructor using the default minimum number of pooled connections.
   * @since 8.3.0
   * @deprecated Since 8.5.1; use {@link #builder()} instead.
   */
  @Deprecated (forRemoval = true, since = "8.5.1")
  public JdbcConfiguration (@Nullable final String sDatabaseType,
                            @Nullable final String sJdbcDriver,
                            @Nullable final String sJdbcUrl,
                            @Nullable final String sJdbcUser,
                            @Nullable final String sJdbcPassword,
                            @Nullable final String sJdbcSchema,
                            final boolean bExecutionTimeWarningEnabled,
                            @NonNull final Duration aExecutionTimeWarning,
                            final boolean bDebugConnections,
                            final boolean bDebugTransactions,
                            final boolean bDebugSQL,
                            final int nPoolingMaxConnections,
                            @NonNull final Duration aPoolingMaxWait,
                            @NonNull final Duration aPoolingBetweenEvictionRuns,
                            @NonNull final Duration aPoolingMinEvictableIdle,
                            @NonNull final Duration aPoolingRemoveAbandonedTimeout,
                            final boolean bPoolingTestOnBorrow)
  {
    this (sDatabaseType,
          sJdbcDriver,
          sJdbcUrl,
          sJdbcUser,
          sJdbcPassword,
          sJdbcSchema,
          bExecutionTimeWarningEnabled,
          aExecutionTimeWarning,
          bDebugConnections,
          bDebugTransactions,
          bDebugSQL,
          DEFAULT_POOLING_MIN_CONNECTIONS,
          nPoolingMaxConnections,
          aPoolingMaxWait,
          aPoolingBetweenEvictionRuns,
          aPoolingMinEvictableIdle,
          aPoolingRemoveAbandonedTimeout,
          DEFAULT_POOLING_MAX_LIFETIME_DURATION,
          bPoolingTestOnBorrow);
  }

  /*
   * Constructor taking durations as raw milliseconds.
   * @deprecated Since 8.3.0; use {@link #builder()} instead.
   */
  @Deprecated (forRemoval = true, since = "8.3.0")
  public JdbcConfiguration (@Nullable final String sDatabaseType,
                            @Nullable final String sJdbcDriver,
                            @Nullable final String sJdbcUrl,
                            @Nullable final String sJdbcUser,
                            @Nullable final String sJdbcPassword,
                            @Nullable final String sJdbcSchema,
                            final boolean bExecutionTimeWarningEnabled,
                            final long nExecutionTimeWarningMilliseconds,
                            final boolean bDebugConnections,
                            final boolean bDebugTransactions,
                            final boolean bDebugSQL,
                            final int nPoolingMaxConnections,
                            final long nPoolingMaxWaitMillis,
                            final long nPoolingBetweenEvictionRunsMillis,
                            final long nPoolingMinEvictableIdleMillis,
                            final long nPoolingRemoveAbandonedTimeoutMillis,
                            final boolean bPoolingTestOnBorrow)
  {
    this (sDatabaseType,
          sJdbcDriver,
          sJdbcUrl,
          sJdbcUser,
          sJdbcPassword,
          sJdbcSchema,
          bExecutionTimeWarningEnabled,
          Duration.ofMillis (nExecutionTimeWarningMilliseconds),
          bDebugConnections,
          bDebugTransactions,
          bDebugSQL,
          DEFAULT_POOLING_MIN_CONNECTIONS,
          nPoolingMaxConnections,
          Duration.ofMillis (nPoolingMaxWaitMillis),
          Duration.ofMillis (nPoolingBetweenEvictionRunsMillis),
          Duration.ofMillis (nPoolingMinEvictableIdleMillis),
          Duration.ofMillis (nPoolingRemoveAbandonedTimeoutMillis),
          DEFAULT_POOLING_MAX_LIFETIME_DURATION,
          bPoolingTestOnBorrow);
  }

  @Nullable
  public String getJdbcDatabaseType ()
  {
    return m_sDatabaseType;
  }

  @Nullable
  public String getJdbcDriver ()
  {
    return m_sJdbcDriver;
  }

  @Nullable
  public String getJdbcUrl ()
  {
    return m_sJdbcUrl;
  }

  @Nullable
  public String getJdbcUser ()
  {
    return m_sJdbcUser;
  }

  @Nullable
  public String getJdbcPassword ()
  {
    return m_sJdbcPassword;
  }

  @Nullable
  public String getJdbcSchema ()
  {
    return m_sJdbcSchema;
  }

  public boolean isJdbcExecutionTimeWarningEnabled ()
  {
    return m_bExecutionTimeWarningEnabled;
  }

  @NonNull
  public Duration getJdbcExecutionTimeWarning ()
  {
    return m_aExecutionTimeWarning;
  }

  public boolean isJdbcDebugConnections ()
  {
    return m_bDebugConnections;
  }

  public boolean isJdbcDebugTransactions ()
  {
    return m_bDebugTransactions;
  }

  public boolean isJdbcDebugSQL ()
  {
    return m_bDebugSQL;
  }

  @CheckForSigned
  public int getJdbcPoolingMinConnections ()
  {
    return m_nPoolingMinConnections;
  }

  @CheckForSigned
  public int getJdbcPoolingMaxConnections ()
  {
    return m_nPoolingMaxConnections;
  }

  @NonNull
  public Duration getJdbcPoolingMaxWait ()
  {
    return m_aPoolingMaxWait;
  }

  @NonNull
  public Duration getJdbcPoolingBetweenEvictionRuns ()
  {
    return m_aPoolingBetweenEvictionRuns;
  }

  @NonNull
  public Duration getJdbcPoolingMinEvictableIdle ()
  {
    return m_aPoolingMinEvictableIdle;
  }

  @NonNull
  public Duration getJdbcPoolingRemoveAbandonedTimeout ()
  {
    return m_aPoolingRemoveAbandonedTimeout;
  }

  @Override
  @NonNull
  public Duration getJdbcPoolingMaxLifetime ()
  {
    return m_aPoolingMaxLifetime;
  }

  public boolean isJdbcPoolingTestOnBorrow ()
  {
    return m_bPoolingTestOnBorrow;
  }

  @Override
  public String toString ()
  {
    return new ToStringGenerator (this).append ("DatabaseType", m_sDatabaseType)
                                       .append ("JdbcDriver", m_sJdbcDriver)
                                       .append ("JdbcUrl", m_sJdbcUrl)
                                       .append ("JdbcUser", m_sJdbcUser)
                                       .appendPassword ("JdbcPassword")
                                       .append ("JdbcSchema", m_sJdbcSchema)
                                       .append ("ExecutionTimeWarningEnabled", m_bExecutionTimeWarningEnabled)
                                       .append ("ExecutionTimeWarning", m_aExecutionTimeWarning)
                                       .append ("DebugConnections", m_bDebugConnections)
                                       .append ("DebugTransactions", m_bDebugTransactions)
                                       .append ("DebugSQL", m_bDebugSQL)
                                       .append ("PoolingMinConnections", m_nPoolingMinConnections)
                                       .append ("PoolingMaxConnections", m_nPoolingMaxConnections)
                                       .append ("PoolingMaxWait", m_aPoolingMaxWait)
                                       .append ("PoolingBetweenEvictionRuns", m_aPoolingBetweenEvictionRuns)
                                       .append ("PoolingMinEvictableIdle", m_aPoolingMinEvictableIdle)
                                       .append ("PoolingRemoveAbandonedTimeout", m_aPoolingRemoveAbandonedTimeout)
                                       .append ("PoolingMaxLifetime", m_aPoolingMaxLifetime)
                                       .append ("PoolingTestOnBorrow", m_bPoolingTestOnBorrow)
                                       .getToString ();
  }

  /**
   * @return A new {@link JdbcConfigurationBuilder} with the default values. Never
   *         <code>null</code>.
   * @since 8.5.6
   */
  @NonNull
  public static JdbcConfigurationBuilder builder ()
  {
    return new JdbcConfigurationBuilder ();
  }

  /**
   * Create a new builder
   *
   * @param aBase
   *        The base object to take over the values from. May not be <code>null</code>.
   * @return A new {@link JdbcConfigurationBuilder} that contains the values of the existing object.
   *         Never <code>null</code>.
   * @since 8.5.6
   */
  @NonNull
  public static JdbcConfigurationBuilder builder (@NonNull final IJdbcConfiguration aBase)
  {
    return new JdbcConfigurationBuilder (aBase);
  }

  /**
   * Builder class for {@link JdbcConfiguration} objects.
   *
   * @author Philip Helger
   * @since 8.5.6
   */
  @NotThreadSafe
  public static class JdbcConfigurationBuilder implements IBuilder <JdbcConfiguration>
  {
    private String m_sDatabaseType;
    private String m_sJdbcDriver;
    private String m_sJdbcUrl;
    private String m_sJdbcUser;
    private String m_sJdbcPassword;
    private String m_sJdbcSchema;
    private boolean m_bExecutionTimeWarningEnabled = DEFAULT_EXECUTION_TIME_WARNING_ENABLED;
    private Duration m_aExecutionTimeWarning = DEFAULT_EXECUTION_TIME_WARNING_DURATION;
    private boolean m_bDebugConnections = DEFAULT_DEBUG_CONNECTIONS;
    private boolean m_bDebugTransactions = DEFAULT_DEBUG_TRANSACTIONS;
    private boolean m_bDebugSQL = DEFAULT_DEBUG_SQL_STATEMENTS;
    private int m_nPoolingMinConnections = DEFAULT_POOLING_MIN_CONNECTIONS;
    private int m_nPoolingMaxConnections = DEFAULT_POOLING_MAX_CONNECTIONS;
    private Duration m_aPoolingMaxWait = DEFAULT_POOLING_MAX_WAIT_DURATION;
    private Duration m_aPoolingBetweenEvictionRuns = DEFAULT_POOLING_BETWEEN_EVICTION_RUNS_DURATION;
    private Duration m_aPoolingMinEvictableIdle = DEFAULT_POOLING_MIN_EVICTABLE_IDLE_DURATION;
    private Duration m_aPoolingRemoveAbandonedTimeout = DEFAULT_POOLING_REMOVE_ABANDONED_DURATION;
    private Duration m_aPoolingMaxLifetime = DEFAULT_POOLING_MAX_LIFETIME_DURATION;
    private boolean m_bPoolingTestOnBorrow = DEFAULT_JDBC_POOLING_TEST_ON_BORROW;

    public JdbcConfigurationBuilder ()
    {}

    public JdbcConfigurationBuilder (@NonNull final IJdbcConfiguration aBase)
    {
      ValueEnforcer.notNull (aBase, "Base");
      databaseType (aBase.getJdbcDatabaseType ()).jdbcDriver (aBase.getJdbcDriver ())
                                                 .jdbcUrl (aBase.getJdbcUrl ())
                                                 .jdbcUser (aBase.getJdbcUser ())
                                                 .jdbcPassword (aBase.getJdbcPassword ())
                                                 .jdbcSchema (aBase.getJdbcSchema ())
                                                 .executionTimeWarningEnabled (aBase.isJdbcExecutionTimeWarningEnabled ())
                                                 .executionTimeWarning (aBase.getJdbcExecutionTimeWarning ())
                                                 .debugConnections (aBase.isJdbcDebugConnections ())
                                                 .debugTransactions (aBase.isJdbcDebugTransactions ())
                                                 .debugSql (aBase.isJdbcDebugSQL ())
                                                 .poolingMinConnections (aBase.getJdbcPoolingMinConnections ())
                                                 .poolingMaxConnections (aBase.getJdbcPoolingMaxConnections ())
                                                 .poolingMaxWait (aBase.getJdbcPoolingMaxWait ())
                                                 .poolingBetweenEvictionRuns (aBase.getJdbcPoolingBetweenEvictionRuns ())
                                                 .poolingMinEvictableIdle (aBase.getJdbcPoolingMinEvictableIdle ())
                                                 .poolingRemoveAbandonedTimeout (aBase.getJdbcPoolingRemoveAbandonedTimeout ())
                                                 .poolingMaxLifetime (aBase.getJdbcPoolingMaxLifetime ())
                                                 .poolingTestOnBorrow (aBase.isJdbcPoolingTestOnBorrow ());
    }

    @Nullable
    public final String databaseType ()
    {
      return m_sDatabaseType;
    }

    @NonNull
    public JdbcConfigurationBuilder databaseType (@Nullable final String s)
    {
      m_sDatabaseType = s;
      return this;
    }

    @Nullable
    public final String jdbcDriver ()
    {
      return m_sJdbcDriver;
    }

    @NonNull
    public JdbcConfigurationBuilder jdbcDriver (@Nullable final String s)
    {
      m_sJdbcDriver = s;
      return this;
    }

    @Nullable
    public final String jdbcUrl ()
    {
      return m_sJdbcUrl;
    }

    @NonNull
    public JdbcConfigurationBuilder jdbcUrl (@Nullable final String s)
    {
      m_sJdbcUrl = s;
      return this;
    }

    @Nullable
    public final String jdbcUser ()
    {
      return m_sJdbcUser;
    }

    @NonNull
    public JdbcConfigurationBuilder jdbcUser (@Nullable final String s)
    {
      m_sJdbcUser = s;
      return this;
    }

    @Nullable
    public final String jdbcPassword ()
    {
      return m_sJdbcPassword;
    }

    @NonNull
    public JdbcConfigurationBuilder jdbcPassword (@Nullable final String s)
    {
      m_sJdbcPassword = s;
      return this;
    }

    @Nullable
    public final String jdbcSchema ()
    {
      return m_sJdbcSchema;
    }

    @NonNull
    public JdbcConfigurationBuilder jdbcSchema (@Nullable final String s)
    {
      m_sJdbcSchema = s;
      return this;
    }

    public final boolean executionTimeWarningEnabled ()
    {
      return m_bExecutionTimeWarningEnabled;
    }

    @NonNull
    public JdbcConfigurationBuilder executionTimeWarningEnabled (final boolean b)
    {
      m_bExecutionTimeWarningEnabled = b;
      return this;
    }

    @NonNull
    public final Duration executionTimeWarning ()
    {
      return m_aExecutionTimeWarning;
    }

    @NonNull
    public JdbcConfigurationBuilder executionTimeWarning (@NonNull final Duration a)
    {
      ValueEnforcer.notNull (a, "ExecutionTimeWarning");
      m_aExecutionTimeWarning = a;
      return this;
    }

    public final boolean debugConnections ()
    {
      return m_bDebugConnections;
    }

    @NonNull
    public JdbcConfigurationBuilder debugConnections (final boolean b)
    {
      m_bDebugConnections = b;
      return this;
    }

    public final boolean debugTransactions ()
    {
      return m_bDebugTransactions;
    }

    @NonNull
    public JdbcConfigurationBuilder debugTransactions (final boolean b)
    {
      m_bDebugTransactions = b;
      return this;
    }

    public final boolean debugSql ()
    {
      return m_bDebugSQL;
    }

    @NonNull
    public JdbcConfigurationBuilder debugSql (final boolean b)
    {
      m_bDebugSQL = b;
      return this;
    }

    @CheckForSigned
    public final int poolingMinConnections ()
    {
      return m_nPoolingMinConnections;
    }

    @NonNull
    public JdbcConfigurationBuilder poolingMinConnections (final int n)
    {
      m_nPoolingMinConnections = n;
      return this;
    }

    @CheckForSigned
    public final int poolingMaxConnections ()
    {
      return m_nPoolingMaxConnections;
    }

    @NonNull
    public JdbcConfigurationBuilder poolingMaxConnections (final int n)
    {
      m_nPoolingMaxConnections = n;
      return this;
    }

    @NonNull
    public final Duration poolingMaxWait ()
    {
      return m_aPoolingMaxWait;
    }

    @NonNull
    public JdbcConfigurationBuilder poolingMaxWait (@NonNull final Duration a)
    {
      ValueEnforcer.notNull (a, "PoolingMaxWait");
      m_aPoolingMaxWait = a;
      return this;
    }

    @NonNull
    public final Duration poolingBetweenEvictionRuns ()
    {
      return m_aPoolingBetweenEvictionRuns;
    }

    @NonNull
    public JdbcConfigurationBuilder poolingBetweenEvictionRuns (@NonNull final Duration a)
    {
      ValueEnforcer.notNull (a, "PoolingBetweenEvictionRuns");
      m_aPoolingBetweenEvictionRuns = a;
      return this;
    }

    @NonNull
    public final Duration poolingMinEvictableIdle ()
    {
      return m_aPoolingMinEvictableIdle;
    }

    @NonNull
    public JdbcConfigurationBuilder poolingMinEvictableIdle (@NonNull final Duration a)
    {
      ValueEnforcer.notNull (a, "PoolingMinEvictableIdle");
      m_aPoolingMinEvictableIdle = a;
      return this;
    }

    @NonNull
    public final Duration poolingRemoveAbandonedTimeout ()
    {
      return m_aPoolingRemoveAbandonedTimeout;
    }

    @NonNull
    public JdbcConfigurationBuilder poolingRemoveAbandonedTimeout (@NonNull final Duration a)
    {
      ValueEnforcer.notNull (a, "PoolingRemoveAbandonedTimeout");
      m_aPoolingRemoveAbandonedTimeout = a;
      return this;
    }

    @NonNull
    public final Duration poolingMaxLifetime ()
    {
      return m_aPoolingMaxLifetime;
    }

    @NonNull
    public JdbcConfigurationBuilder poolingMaxLifetime (@NonNull final Duration a)
    {
      ValueEnforcer.notNull (a, "PoolingMaxLifetime");
      m_aPoolingMaxLifetime = a;
      return this;
    }

    public final boolean poolingTestOnBorrow ()
    {
      return m_bPoolingTestOnBorrow;
    }

    @NonNull
    public JdbcConfigurationBuilder poolingTestOnBorrow (final boolean b)
    {
      m_bPoolingTestOnBorrow = b;
      return this;
    }

    @NonNull
    public JdbcConfiguration build ()
    {
      // Everything is optional - nothing to check
      return new JdbcConfiguration (m_sDatabaseType,
                                    m_sJdbcDriver,
                                    m_sJdbcUrl,
                                    m_sJdbcUser,
                                    m_sJdbcPassword,
                                    m_sJdbcSchema,
                                    m_bExecutionTimeWarningEnabled,
                                    m_aExecutionTimeWarning,
                                    m_bDebugConnections,
                                    m_bDebugTransactions,
                                    m_bDebugSQL,
                                    m_nPoolingMinConnections,
                                    m_nPoolingMaxConnections,
                                    m_aPoolingMaxWait,
                                    m_aPoolingBetweenEvictionRuns,
                                    m_aPoolingMinEvictableIdle,
                                    m_aPoolingRemoveAbandonedTimeout,
                                    m_aPoolingMaxLifetime,
                                    m_bPoolingTestOnBorrow);
    }
  }
}
