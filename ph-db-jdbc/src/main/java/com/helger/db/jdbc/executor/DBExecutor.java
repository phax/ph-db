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
package com.helger.db.jdbc.executor;

import java.io.IOException;
import java.io.Reader;
import java.io.Serializable;
import java.sql.Clob;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Duration;
import java.util.Calendar;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.helger.annotation.CheckForSigned;
import com.helger.annotation.Nonempty;
import com.helger.annotation.Nonnegative;
import com.helger.annotation.WillClose;
import com.helger.annotation.concurrent.GuardedBy;
import com.helger.annotation.concurrent.NotThreadSafe;
import com.helger.annotation.style.CodingStyleguideUnaware;
import com.helger.annotation.style.ReturnsMutableObject;
import com.helger.base.CGlobal;
import com.helger.base.callback.CallbackList;
import com.helger.base.callback.ICallback;
import com.helger.base.callback.exception.IExceptionCallback;
import com.helger.base.concurrent.SimpleReadWriteLock;
import com.helger.base.enforce.ValueEnforcer;
import com.helger.base.iface.IThrowingRunnable;
import com.helger.base.io.nonblocking.NonBlockingBufferedReader;
import com.helger.base.io.stream.StreamHelper;
import com.helger.base.state.EChange;
import com.helger.base.state.ESuccess;
import com.helger.base.state.ETriState;
import com.helger.base.timing.StopWatch;
import com.helger.base.tostring.ToStringGenerator;
import com.helger.base.wrapper.Wrapper;
import com.helger.collection.commons.CommonsArrayList;
import com.helger.collection.commons.ICommonsList;
import com.helger.db.api.EDatabaseSystemType;
import com.helger.db.api.callback.IExecutionTimeExceededCallback;
import com.helger.db.api.callback.LoggingExecutionTimeExceededCallback;
import com.helger.db.api.config.JdbcConfiguration;
import com.helger.db.api.jdbc.JDBCHelper;
import com.helger.db.api.telemetry.CDBTelemetry;
import com.helger.db.jdbc.ConnectionFromDataSource;
import com.helger.db.jdbc.IHasConnection;
import com.helger.db.jdbc.IHasDataSource;
import com.helger.db.jdbc.callback.GetSingleGeneratedKeyCallback;
import com.helger.db.jdbc.callback.IConnectionStatusChangeCallback;
import com.helger.db.jdbc.callback.IGeneratedKeysCallback;
import com.helger.db.jdbc.callback.IPreparedStatementDataProvider;
import com.helger.db.jdbc.callback.IResultSetRowCallback;
import com.helger.db.jdbc.callback.IUpdatedRowCountCallback;
import com.helger.db.jdbc.callback.UpdatedRowCountCallback;
import com.helger.diagnostics.callback.exception.LoggingExceptionCallback;
import com.helger.telemetry.ITelemetrySpan;
import com.helger.telemetry.IThrowingSpanConsumer;

/**
 * Simple wrapper around common JDBC functionality.
 *
 * @author Philip Helger
 */
@NotThreadSafe
public class DBExecutor implements Serializable
{
  @FunctionalInterface
  private interface IWithConnectionCallback extends ICallback
  {
    void run (@NonNull Connection aConnection) throws SQLException;
  }

  @FunctionalInterface
  private interface IWithStatementCallback extends ICallback
  {
    void run (@NonNull Statement aStatement) throws SQLException;
  }

  @FunctionalInterface
  private interface IWithPreparedStatementCallback extends ICallback
  {
    void run (@NonNull PreparedStatement aPreparedStatement, @NonNull ITelemetrySpan aSpan) throws SQLException;
  }

  @FunctionalInterface
  private interface IConnectionExecutor
  {
    @NonNull
    ESuccess execute (@NonNull IWithConnectionCallback aCB,
                      @Nullable IExceptionCallback <? super Exception> aExtraExCB);
  }

  /**
   * By default ph-telemetry spans and metrics are emitted
   *
   * @since 8.5.0
   */
  public static final boolean DEFAULT_TELEMETRY = true;
  /**
   * By default the SQL text is attached to the telemetry spans
   *
   * @since 8.5.0
   */
  public static final boolean DEFAULT_TELEMETRY_SQL_TEXT = true;

  private static final Logger LOGGER = LoggerFactory.getLogger (DBExecutor.class);

  private static final AtomicLong COUNTER_CONNECTION = new AtomicLong (0);
  private static final AtomicLong COUNTER_CONNECTION_OPEN = new AtomicLong (0);
  private static final AtomicLong COUNTER_CONNECTION_CLOSE = new AtomicLong (0);
  private static final AtomicLong COUNTER_SQL_STATEMENT = new AtomicLong (0);
  private static final AtomicLong COUNTER_TRANSACTION = new AtomicLong (0);

  private static final SimpleReadWriteLock RW_LOCK = new SimpleReadWriteLock ();
  private static final AtomicBoolean CARE_ABOUT_CONNECTION_STATUS = new AtomicBoolean (false);
  @GuardedBy ("RW_LOCK")
  private static ETriState s_eConnectionEstablished = ETriState.UNDEFINED;
  @GuardedBy ("RW_LOCK")
  private static IConnectionStatusChangeCallback s_aConnectionStatusChangeCallback;

  private final IHasConnection m_aConnectionProvider;
  private final CallbackList <IExceptionCallback <? super Exception>> m_aExceptionCallbacks = new CallbackList <> ();
  private IConnectionExecutor m_aConnectionExecutor;
  // The thread that currently owns an open transaction (if any). While set, the
  // transaction-bound connection executor may only be used from this thread.
  private volatile Thread m_aTransactionOwnerThread;

  private Duration m_aExecutionWarnDuration = JdbcConfiguration.DEFAULT_EXECUTION_TIME_WARNING_DURATION;
  private static final CallbackList <IExecutionTimeExceededCallback> EXECUTION_TIME_EXCEEDED_HANDLERS = new CallbackList <> ();

  static
  {
    EXECUTION_TIME_EXCEEDED_HANDLERS.add (new LoggingExecutionTimeExceededCallback (true));
  }

  private final AtomicInteger m_aTransactionLevel = new AtomicInteger (0);
  // SQL operations report failures through return values/callbacks, so remember
  // them even if the transaction callback does not throw an exception.
  private boolean m_bNeedToRollbackTransaction;
  // The first exception that made the transaction fail. Used as the cause of the
  // synthetic exception that triggers the rollback of the enclosing transaction.
  private Exception m_aRollbackTransactionCause;

  private boolean m_bDebugConnections = JdbcConfiguration.DEFAULT_DEBUG_CONNECTIONS;
  private boolean m_bDebugTransactions = JdbcConfiguration.DEFAULT_DEBUG_TRANSACTIONS;
  private boolean m_bDebugSQLStatements = JdbcConfiguration.DEFAULT_DEBUG_SQL_STATEMENTS;

  private EDatabaseSystemType m_eDBSystemType;
  private boolean m_bTelemetry = DEFAULT_TELEMETRY;
  private boolean m_bTelemetrySQLText = DEFAULT_TELEMETRY_SQL_TEXT;

  public DBExecutor (@NonNull final IHasDataSource aDataSourceProvider)
  {
    this (ConnectionFromDataSource.create (aDataSourceProvider));
  }

  public DBExecutor (@NonNull final IHasConnection aConnectionProvider)
  {
    ValueEnforcer.notNull (aConnectionProvider, "ConnectionProvider");
    m_aConnectionProvider = aConnectionProvider;
    m_aExceptionCallbacks.add (new LoggingExceptionCallback ());
    m_aConnectionExecutor = this::withNewConnectionDo;
  }

  /**
   * @return The internal connection provider. Never <code>null</code>. Don't use that except you
   *         know what you are doing.
   * @since 6.7.2
   */
  @NonNull
  public final IHasConnection getConnectionProvider ()
  {
    return m_aConnectionProvider;
  }

  /**
   * Debug logging method. Only invoked if the respective "debug log" member is set to true
   *
   * @param sMessage
   *        The message to log. May not be <code>null</code>.
   */
  protected static final void debugLog (@NonNull final String sMessage)
  {
    LOGGER.info (sMessage);
  }

  /**
   * @return <code>true</code> if we care about the connection status, <code>false</code> if not.
   *         Default is <code>false</code>. Only if this method returns true,
   *         {@link #setConnectionEstablished(ETriState)} is called.
   * @since v6.6.1
   */
  public static final boolean isCareAboutConnectionStatus ()
  {
    return CARE_ABOUT_CONNECTION_STATUS.get ();
  }

  /**
   * @param bCare
   *        <code>true</code> if connection status should be cared about, <code>false</code> if not.
   * @since v6.6.1
   */
  public static final void setCareAboutConnectionStatus (final boolean bCare)
  {
    CARE_ABOUT_CONNECTION_STATUS.set (bCare);
  }

  /**
   * @return The current "connection established" state. Never <code>null</code>.
   */
  @NonNull
  public static final ETriState getConnectionEstablished ()
  {
    return RW_LOCK.readLockedGet (() -> s_eConnectionEstablished);
  }

  /**
   * Set the "Connection established" state. This method is only called, if
   * {@link #isCareAboutConnectionStatus()} returns <code>true</code>.
   *
   * @param eNewState
   *        The new state. May not be <code>null</code>.
   */
  public static final void setConnectionEstablished (@NonNull final ETriState eNewState)
  {
    ValueEnforcer.notNull (eNewState, "NewState");
    if (eNewState != getConnectionEstablished ())
    {
      final Wrapper <ETriState> aOldState = new Wrapper <> ();

      // Change value
      final EChange eChange = RW_LOCK.writeLockedGet (() -> {
        aOldState.set (s_eConnectionEstablished);
        // Check again in write lock
        if (eNewState == aOldState.get ())
          return EChange.UNCHANGED;

        s_eConnectionEstablished = eNewState;
        return EChange.CHANGED;
      });
      if (eChange.isChanged ())
      {
        LOGGER.info ("Setting connection established state from " + aOldState.get () + " to " + eNewState);

        // Callback only if something changed
        RW_LOCK.readLocked (() -> {
          if (s_aConnectionStatusChangeCallback != null)
            s_aConnectionStatusChangeCallback.onConnectionStatusChanged (aOldState.get (), eNewState);
        });
      }
    }
  }

  /**
   * Reset the "Connection established" flag. This is a shortcut for
   * <code>setConnectionEstablished (ETriState.UNDEFINED)</code>.
   */
  public static final void resetConnectionEstablished ()
  {
    if (CARE_ABOUT_CONNECTION_STATUS.get ())
      setConnectionEstablished (ETriState.UNDEFINED);
  }

  /**
   * @return The callback to be invoked, if the connection status changes. May be <code>null</code>.
   */
  @Nullable
  public static final IConnectionStatusChangeCallback getConnectionStatusChangeCallback ()
  {
    return RW_LOCK.readLockedGet (() -> s_aConnectionStatusChangeCallback);
  }

  /**
   * Set the callback to be invoked, if the connection status changes. Only one callback can be
   * invoked.
   *
   * @param aCB
   *        The callback to be invoked. May be <code>null</code>.
   */
  public static final void setConnectionStatusChangeCallback (@Nullable final IConnectionStatusChangeCallback aCB)
  {
    RW_LOCK.writeLocked (() -> s_aConnectionStatusChangeCallback = aCB);
  }

  /**
   * @return The mutable list of exception callbacks to be invoked in case of an Exception.
   */
  @NonNull
  @ReturnsMutableObject
  public final CallbackList <IExceptionCallback <? super Exception>> exceptionCallbacks ()
  {
    return m_aExceptionCallbacks;
  }

  /**
   * @return The number of milliseconds after which a warning is emitted or a value &le; 0 to
   *         indicate that the value is not relevant.
   */
  @CheckForSigned
  @Deprecated (forRemoval = true, since = "8.4.0")
  public final long getExecutionDurationWarnMS ()
  {
    return m_aExecutionWarnDuration.toMillis ();
  }

  /**
   * @return The duration after which a warning is emitted. Use a negative value to indicate that
   *         the value is not relevant.
   * @deprecated Use {@link #getExecutionWarnDuration()} instead
   */
  @NonNull
  @Deprecated (forRemoval = true, since = "8.4.0")
  public final Duration getExecutionDuration ()
  {
    return getExecutionWarnDuration ();
  }

  /**
   * @return The duration after which a warning is emitted. Use a negative value to indicate that
   *         the value is not relevant.
   */
  @NonNull
  public final Duration getExecutionWarnDuration ()
  {
    return m_aExecutionWarnDuration;
  }

  /**
   * Check if the execution duration warning is enabled or not. This uses the defined execution
   * duration.
   *
   * @return <code>true</code> if the execution duration warning is enabled, <code>false</code> if
   *         not.
   * @see #getExecutionDurationWarnMS()
   * @see #setExecutionWarnDuration(Duration)
   * @deprecated Use {@link #isExecutionWarnDurationEnabled()} instead
   */
  @Deprecated (forRemoval = true, since = "8.4.0")
  public final boolean isExecutionDurationWarnEnabled ()
  {
    return isExecutionWarnDurationEnabled ();
  }

  /**
   * Check if the execution duration warning is enabled or not. This uses the defined execution
   * duration.
   *
   * @return <code>true</code> if the execution duration warning is enabled, <code>false</code> if
   *         not.
   * @see #getExecutionDurationWarnMS()
   * @see #setExecutionWarnDuration(Duration)
   */
  public final boolean isExecutionWarnDurationEnabled ()
  {
    return m_aExecutionWarnDuration.compareTo (Duration.ZERO) > 0;
  }

  /**
   * Set the execution duration warning.
   *
   * @param aExecutionWarnDuration
   *        All positive durations enable the warning, all other values disable the warning. May not
   *        be <code>null</code>.
   * @return this for chaining
   * @since 8.4.0
   */
  @NonNull
  public final DBExecutor setExecutionWarnDuration (@NonNull final Duration aExecutionWarnDuration)
  {
    ValueEnforcer.notNull (aExecutionWarnDuration, "ExecutionWarnDuration");
    m_aExecutionWarnDuration = aExecutionWarnDuration;
    return this;
  }

  /**
   * Set the execution duration warning milliseconds.
   *
   * @param nExecutionDurationWarnMS
   *        All values &gt; 0 enable the warning, all other values disable the warning.
   * @return this for chaining
   * @deprecated Since 8.4.0; use {@link #setExecutionWarnDuration(Duration)} instead.
   */
  @NonNull
  @Deprecated (forRemoval = true, since = "8.4.0")
  public final DBExecutor setExecutionDurationWarnMS (final long nExecutionDurationWarnMS)
  {
    return setExecutionWarnDuration (Duration.ofMillis (nExecutionDurationWarnMS));
  }

  /**
   * Get the custom exception handler list.
   *
   * @return Never <code>null</code>.
   */
  @NonNull
  @ReturnsMutableObject
  public static final CallbackList <IExecutionTimeExceededCallback> executionTimeExceededHandlers ()
  {
    return EXECUTION_TIME_EXCEEDED_HANDLERS;
  }

  public final void onExecutionTimeExceeded (@NonNull final String sMsg, @Nonnegative final Duration aExecutionDuration)
  {
    EXECUTION_TIME_EXCEEDED_HANDLERS.forEach (x -> x.onExecutionTimeExceeded (sMsg,
                                                                              aExecutionDuration,
                                                                              m_aExecutionWarnDuration));
  }

  /**
   * @return <code>true</code> if DB connection creation and destruction should be debug logged,
   *         <code>false</code> otherwise.
   * @see #setDebugConnections(boolean)
   */
  public final boolean isDebugConnections ()
  {
    return m_bDebugConnections;
  }

  /**
   * Enable or disable the debug logging of DB connection actions.
   *
   * @param bDebugConnections
   *        <code>true</code> to enable debug logging, <code>false</code> to not do it
   * @return this for chaining
   * @see #isDebugConnections()
   */
  @NonNull
  public final DBExecutor setDebugConnections (final boolean bDebugConnections)
  {
    m_bDebugConnections = bDebugConnections;
    return this;
  }

  /**
   * @return <code>true</code> if DB transaction handling should be debug logged, <code>false</code>
   *         otherwise.
   * @see #setDebugTransactions(boolean)
   */
  public final boolean isDebugTransactions ()
  {
    return m_bDebugTransactions;
  }

  /**
   * Enable or disable the debug logging of DB transaction actions.
   *
   * @param bDebugTransactions
   *        <code>true</code> to enable debug logging, <code>false</code> to not do it
   * @return this for chaining
   * @see #isDebugTransactions()
   */
  @NonNull
  public final DBExecutor setDebugTransactions (final boolean bDebugTransactions)
  {
    m_bDebugTransactions = bDebugTransactions;
    return this;
  }

  /**
   * @return <code>true</code> if SQL statements should be debug logged, <code>false</code>
   *         otherwise.
   * @see #setDebugSQLStatements(boolean)
   */
  public final boolean isDebugSQLStatements ()
  {
    return m_bDebugSQLStatements;
  }

  /**
   * Enable or disable the debug logging of SQL statements.
   *
   * @param bDebugSQLStatements
   *        <code>true</code> to enable debug logging, <code>false</code> to not do it
   * @return this for chaining
   * @see #isDebugSQLStatements()
   */
  @NonNull
  public final DBExecutor setDebugSQLStatements (final boolean bDebugSQLStatements)
  {
    m_bDebugSQLStatements = bDebugSQLStatements;
    return this;
  }

  /**
   * @return The database system this executor talks to, or <code>null</code> if it was not set. It
   *         is only used as the <code>db.system.name</code> telemetry attribute.
   * @see #setDatabaseSystemType(EDatabaseSystemType)
   * @since 8.5.0
   */
  @Nullable
  public final EDatabaseSystemType getDatabaseSystemType ()
  {
    return m_eDBSystemType;
  }

  /**
   * Set the database system this executor talks to. This is optional information, that is solely
   * used to enrich the emitted telemetry with the <code>db.system.name</code> attribute - without
   * it, that attribute is simply omitted.
   *
   * @param eDBSystemType
   *        The database system in use. May be <code>null</code>.
   * @return this for chaining
   * @since 8.5.0
   */
  @NonNull
  public final DBExecutor setDatabaseSystemType (@Nullable final EDatabaseSystemType eDBSystemType)
  {
    m_eDBSystemType = eDBSystemType;
    return this;
  }

  /**
   * @return <code>true</code> if ph-telemetry spans and metrics are emitted, <code>false</code> if
   *         not. Default is {@link #DEFAULT_TELEMETRY}.
   * @see #setTelemetry(boolean)
   * @since 8.5.0
   */
  public final boolean isTelemetry ()
  {
    return m_bTelemetry;
  }

  /**
   * Enable or disable the emission of ph-telemetry spans and metrics. If no telemetry SPI is
   * registered at all, the emission is a cheap no-op anyway - disable this only to keep a
   * particularly hot execution path free of any telemetry overhead.
   *
   * @param bTelemetry
   *        <code>true</code> to emit telemetry, <code>false</code> to not do it
   * @return this for chaining
   * @see #isTelemetry()
   * @since 8.5.0
   */
  @NonNull
  public final DBExecutor setTelemetry (final boolean bTelemetry)
  {
    m_bTelemetry = bTelemetry;
    return this;
  }

  /**
   * @return <code>true</code> if the SQL text is attached to the telemetry spans,
   *         <code>false</code> if not. Default is {@link #DEFAULT_TELEMETRY_SQL_TEXT}.
   * @see #setTelemetrySQLText(boolean)
   * @since 8.5.0
   */
  public final boolean isTelemetrySQLText ()
  {
    return m_bTelemetrySQLText;
  }

  /**
   * Enable or disable the <code>db.query.text</code> span attribute. Prepared statements only carry
   * the parameterized SQL text, but the SQL passed to {@link #executeStatement(String)} and
   * {@link #queryAll(String)} may contain literal values - disable this, if such values must not
   * leave the process.
   *
   * @param bTelemetrySQLText
   *        <code>true</code> to attach the SQL text, <code>false</code> to not do it
   * @return this for chaining
   * @see #isTelemetrySQLText()
   * @since 8.5.0
   */
  @NonNull
  public final DBExecutor setTelemetrySQLText (final boolean bTelemetrySQLText)
  {
    m_bTelemetrySQLText = bTelemetrySQLText;
    return this;
  }

  @CodingStyleguideUnaware ("Needs to be synchronized!")
  @NonNull
  protected final ESuccess withNewConnectionDo (@NonNull final IWithConnectionCallback aCB,
                                                @Nullable final IExceptionCallback <? super Exception> aExtraExCB)
  {
    final long nConnectionID = COUNTER_CONNECTION.incrementAndGet ();
    if (getConnectionEstablished ().isFalse ())
    {
      // Avoid trying again
      if (m_bDebugConnections)
        debugLog ("Refuse to open SQL Connection [" + nConnectionID + "] because it failed previously");
      DBExecutorTelemetry.onConnectionRefused (m_bTelemetry, m_eDBSystemType);
      return ESuccess.FAILURE;
    }

    Connection aConnection = null;
    boolean bConnectionActive = false;
    try
    {
      if (m_bDebugConnections)
        debugLog ("Opening a new SQL Connection [" + nConnectionID + "]");

      // Get connection
      COUNTER_CONNECTION_OPEN.incrementAndGet ();
      final StopWatch aSWConnectionAcquire = StopWatch.createdStarted ();
      try
      {
        aConnection = m_aConnectionProvider.getConnection ();
      }
      finally
      {
        DBExecutorTelemetry.onConnectionAcquired (m_bTelemetry,
                                                  m_eDBSystemType,
                                                  aSWConnectionAcquire.stopAndGetDuration (),
                                                  aConnection != null);
      }
      if (aConnection == null)
      {
        LOGGER.warn ("  Failed to open SQL Connection [" + nConnectionID + "]");
        return ESuccess.FAILURE;
      }

      if (m_bDebugConnections)
        debugLog ("  Opened SQL Connection [" + nConnectionID + "] is " + aConnection);
      try
      {
        if (aConnection.isClosed ())
          throw new DBNoConnectionException ("Received a closed connection from provider " + m_aConnectionProvider);
      }
      catch (final SQLException ex)
      {
        // Ignore
      }
      if (CARE_ABOUT_CONNECTION_STATUS.get ())
        setConnectionEstablished (ETriState.TRUE);

      // Okay, connection was established
      DBExecutorTelemetry.addActiveConnections (m_bTelemetry, m_eDBSystemType, +1);
      bConnectionActive = true;

      // Now do the main work
      return withExistingConnectionDo (aConnection, aCB, aExtraExCB);
    }
    catch (final DBNoConnectionException ex)
    {
      // Error creating a connection
      if (CARE_ABOUT_CONNECTION_STATUS.get ())
      {
        setConnectionEstablished (ETriState.FALSE);
        LOGGER.warn ("Connection could not be established. Remembering this status.");
      }

      // Invoke callback
      m_aExceptionCallbacks.forEach (x -> x.onException (ex));
      if (aExtraExCB != null)
        aExtraExCB.onException (ex);
      return ESuccess.FAILURE;
    }
    finally
    {
      if (bConnectionActive)
        DBExecutorTelemetry.addActiveConnections (m_bTelemetry, m_eDBSystemType, -1);

      // Close connection again (if necessary)
      if (aConnection != null && m_aConnectionProvider.shouldCloseConnection ())
      {
        if (m_bDebugConnections)
          debugLog ("Now closing SQL Connection [" + nConnectionID + "] " + aConnection);
        if (JDBCHelper.close (aConnection).isSuccess ())
        {
          if (m_bDebugConnections)
            debugLog ("  Closed SQL Connection [" + nConnectionID + "] " + aConnection);
        }
        else
        {
          if (m_bDebugConnections)
            debugLog ("  Failed to close SQL Connection [" + nConnectionID + "] " + aConnection);
        }
        COUNTER_CONNECTION_CLOSE.incrementAndGet ();
      }

      if (m_bDebugConnections)
      {
        debugLog ("Opened " +
                  COUNTER_CONNECTION_OPEN.intValue () +
                  " and closed " +
                  COUNTER_CONNECTION_CLOSE.intValue () +
                  " connections");
      }
    }
  }

  @NonNull
  protected final ESuccess withExistingConnectionDo (@NonNull final Connection aConnection,
                                                     @NonNull final IWithConnectionCallback aCB,
                                                     @Nullable final IExceptionCallback <? super Exception> aExtraExCB)
  {
    ValueEnforcer.notNull (aConnection, "Connection");
    ValueEnforcer.notNull (aCB, "CB");

    ESuccess eCommited = ESuccess.FAILURE;
    try
    {
      // Perform action on connection
      aCB.run (aConnection);

      // Commit
      eCommited = JDBCHelper.commit (aConnection);
    }
    catch (final SQLException | RuntimeException ex)
    {
      // Invoke callback
      m_aExceptionCallbacks.forEach (x -> x.onException (ex));
      if (aExtraExCB != null)
        aExtraExCB.onException (ex);
      return ESuccess.FAILURE;
    }
    finally
    {
      // Failure? Roll back!
      if (eCommited.isFailure ())
        JDBCHelper.rollback (aConnection);
    }
    return eCommited;
  }

  protected static void handleGeneratedKeys (@NonNull final ResultSet aGeneratedKeysRS,
                                             @NonNull final IGeneratedKeysCallback aGeneratedKeysCB) throws SQLException
  {
    final int nColCount = aGeneratedKeysRS.getMetaData ().getColumnCount ();
    final ICommonsList <ICommonsList <Object>> aValues = new CommonsArrayList <> ();
    while (aGeneratedKeysRS.next ())
    {
      final ICommonsList <Object> aRow = new CommonsArrayList <> (nColCount);
      for (int nCol = 1; nCol <= nColCount; ++nCol)
        aRow.add (aGeneratedKeysRS.getObject (nCol));
      aValues.add (aRow);
    }
    aGeneratedKeysCB.onGeneratedKeys (aValues);
  }

  /**
   * Central entry point for executing something on a connection. While a transaction is open, the
   * connection executor is bound to that transaction's connection; this instance is
   * <code>@NotThreadSafe</code>, so using it concurrently from another thread would silently run on
   * the foreign transaction's connection. This guard turns that data-corruption scenario into a
   * fail-fast {@link IllegalStateException}.
   *
   * @param aWithConnectionCB
   *        The callback to run on the connection. May not be <code>null</code>.
   * @param aExtraExCB
   *        The optional extra exception callback. May be <code>null</code>.
   * @return The execution result. Never <code>null</code>.
   */
  @NonNull
  private ESuccess _executeInConnection (@NonNull final IWithConnectionCallback aWithConnectionCB,
                                         @Nullable final IExceptionCallback <? super Exception> aExtraExCB)
  {
    final Thread aOwnerThread = m_aTransactionOwnerThread;
    if (aOwnerThread != null && aOwnerThread != Thread.currentThread ())
      throw new IllegalStateException ("This DBExecutor is not thread safe and is currently bound to an open transaction on thread '" +
                                       aOwnerThread.getName () +
                                       "'. Concurrent use from thread '" +
                                       Thread.currentThread ().getName () +
                                       "' would execute on the foreign transaction's connection and corrupt data. Use a dedicated DBExecutor instance per thread.");
    return m_aConnectionExecutor.execute (aWithConnectionCB, aExtraExCB);
  }

  /**
   * Execute something on the connection of the currently open transaction. Contrary to
   * {@link #withExistingConnectionDo(Connection, IWithConnectionCallback, IExceptionCallback)} this
   * neither commits nor rolls back, because the connection is owned by the enclosing transaction. A
   * failure is remembered instead, so that the enclosing transaction is rolled back even if the
   * caller evaluates the return value and continues.
   *
   * @param aConnection
   *        The connection of the enclosing transaction. May not be <code>null</code>.
   * @param aCB
   *        The callback to run on the connection. May not be <code>null</code>.
   * @param aExtraExCB
   *        The optional extra exception callback. May be <code>null</code>.
   * @return {@link ESuccess#SUCCESS} if the callback was executed without an exception. Never
   *         <code>null</code>.
   */
  @NonNull
  private ESuccess _withTransactionConnectionDo (@NonNull final Connection aConnection,
                                                 @NonNull final IWithConnectionCallback aCB,
                                                 @Nullable final IExceptionCallback <? super Exception> aExtraExCB)
  {
    ValueEnforcer.notNull (aConnection, "Connection");
    ValueEnforcer.notNull (aCB, "CB");

    try
    {
      // Perform action on connection
      aCB.run (aConnection);
    }
    catch (final SQLException | RuntimeException ex)
    {
      // Neither commit nor rollback - that is up to the enclosing transaction
      m_bNeedToRollbackTransaction = true;
      // Remember the first failure only - that is the root cause
      if (m_aRollbackTransactionCause == null)
        m_aRollbackTransactionCause = ex;

      // Invoke callback
      m_aExceptionCallbacks.forEach (x -> x.onException (ex));
      if (aExtraExCB != null)
        aExtraExCB.onException (ex);
      return ESuccess.FAILURE;
    }
    return ESuccess.SUCCESS;
  }

  /**
   * Run with a shared transaction connection. Nested calls join the outer transaction; a failed SQL
   * operation or nested transaction marks it for rollback even if the runnable subsequently returns
   * normally. The connection provider must supply a connection with auto-commit disabled.
   *
   * @param aRunnable
   *        The transaction callback. May not be <code>null</code>.
   * @return The transaction result. Never <code>null</code>.
   */
  @NonNull
  public final ESuccess performInTransaction (@NonNull final IThrowingRunnable <Exception> aRunnable)
  {
    return performInTransaction (aRunnable, null);
  }

  @NonNull
  public final ESuccess performInTransaction (@NonNull final IThrowingRunnable <Exception> aRunnable,
                                              @Nullable final IExceptionCallback <? super Exception> aExtraExCB)
  {
    final IWithConnectionCallback aWithConnectionCB = aConnection -> {
      // First level has 1
      final int nTransactionLevel = m_aTransactionLevel.incrementAndGet ();
      try
      {
        // Inside the try, so that the finally block restores the transaction level
        // even if e.g. getAutoCommit throws
        if (nTransactionLevel == 1)
        {
          // A connection with auto-commit enabled commits every statement on its own, so
          // that neither the commit nor the rollback at the end of this transaction has
          // any effect - that would silently degrade this transaction to no transaction
          if (aConnection.getAutoCommit ())
            LOGGER.error ("The connection " +
                          aConnection +
                          " provided for a transaction has auto-commit enabled - every statement is committed on its own and the rollback of this transaction will have no effect");

          // Init transaction specific settings
          m_bNeedToRollbackTransaction = false;
          m_aRollbackTransactionCause = null;
          // Remember the owning thread, so that concurrent use of this
          // @NotThreadSafe instance from another thread fails fast instead of
          // silently executing on this transaction's connection
          m_aTransactionOwnerThread = Thread.currentThread ();
        }

        final long nTransactionID = COUNTER_TRANSACTION.incrementAndGet ();
        if (m_bDebugTransactions)
          debugLog ("Starting a level " + nTransactionLevel + " transaction [" + nTransactionID + "]");

        final IThrowingSpanConsumer <SQLException> aTransactionRunner = aSpan -> {
          // Avoid creating a new connection
          final IConnectionExecutor aOldConnectionExecutor = m_aConnectionExecutor;
          m_aConnectionExecutor = (aCB2, aExCB2) -> _withTransactionConnectionDo (aConnection, aCB2, aExCB2);
          try
          {
            // Run the callback
            aRunnable.run ();

            // Evaluate the status
            if (nTransactionLevel == 1)
            {
              if (m_bNeedToRollbackTransaction)
                throw new SQLException ("Transaction marked for rollback by a failed SQL operation or nested transaction",
                                        m_aRollbackTransactionCause);

              if (m_bDebugTransactions)
                debugLog ("Now commiting level " + nTransactionLevel + " transaction [" + nTransactionID + "]");

              // Commit transaction
              aConnection.commit ();
              DBExecutorTelemetry.onTransactionEnd (m_bTelemetry,
                                                    aSpan,
                                                    m_eDBSystemType,
                                                    CDBTelemetry.TRANSACTION_OUTCOME_COMMITTED,
                                                    nTransactionLevel);
            }
            else
            {
              // Don't commit nested transaction
              if (m_bDebugTransactions)
              {
                debugLog ("Not commiting level " +
                          nTransactionLevel +
                          " transaction [" +
                          nTransactionID +
                          "] because it is nested");
              }
              DBExecutorTelemetry.onTransactionEnd (m_bTelemetry,
                                                    aSpan,
                                                    m_eDBSystemType,
                                                    CDBTelemetry.TRANSACTION_OUTCOME_NESTED,
                                                    nTransactionLevel);
            }
          }
          catch (final Exception ex)
          {
            // Something wen't wrong in this transaction
            if (nTransactionLevel == 1)
            {
              if (m_bDebugTransactions)
              {
                debugLog ("Now rolling back level " +
                          nTransactionLevel +
                          " transaction [" +
                          nTransactionID +
                          "]: " +
                          ex.getClass ().getName () +
                          " - " +
                          ex.getMessage ());
              }

              // Rollback transaction
              aConnection.rollback ();
            }
            else
            {
              // Nothing to do on nested transaction
              if (m_bDebugTransactions)
              {
                debugLog ("Not rolling back level " +
                          nTransactionLevel +
                          " transaction [" +
                          nTransactionID +
                          "] because it is nested");
              }
            }
            DBExecutorTelemetry.onTransactionEnd (m_bTelemetry,
                                                  aSpan,
                                                  m_eDBSystemType,
                                                  CDBTelemetry.TRANSACTION_OUTCOME_ROLLED_BACK,
                                                  nTransactionLevel);

            // Exception handler
            if (aExtraExCB != null)
              aExtraExCB.onException (ex);

            // Propagate
            if (ex instanceof final RuntimeException rex)
              throw rex;
            if (ex instanceof final SQLException sqlex)
              throw sqlex;
            throw new SQLException ("Caught exception while perfoming something in a level " +
                                    nTransactionLevel +
                                    " transaction [" +
                                    nTransactionID +
                                    "]",
                                    ex);
          }
          finally
          {
            // Reset state
            m_aConnectionExecutor = aOldConnectionExecutor;

            if (m_bDebugTransactions)
              debugLog ("Finished level " + nTransactionLevel + " transaction [" + nTransactionID + "]");
          }
        };
        // Do it
        DBExecutorTelemetry.withTransactionDo (m_bTelemetry,
                                               m_eDBSystemType,
                                               nTransactionID,
                                               nTransactionLevel,
                                               aTransactionRunner);
      }
      finally
      {
        if (m_aTransactionLevel.decrementAndGet () == 0)
        {
          m_bNeedToRollbackTransaction = false;
          m_aRollbackTransactionCause = null;
          // Transaction fully finished - release the thread ownership
          m_aTransactionOwnerThread = null;
        }
      }
    };
    return _executeInConnection (aWithConnectionCB, aExtraExCB);
  }

  @NonNull
  protected final ESuccess withStatementDo (@NonNull final IWithStatementCallback aCB,
                                            @Nullable final IGeneratedKeysCallback aGeneratedKeysCB,
                                            @Nullable final IExceptionCallback <? super Exception> aExtraExCB)
  {
    final IWithConnectionCallback aWithConnectionCB = aConnection -> {
      Statement aStatement = null;
      try
      {
        aStatement = aConnection.createStatement ();
        aCB.run (aStatement);

        if (aGeneratedKeysCB != null)
          handleGeneratedKeys (aStatement.getGeneratedKeys (), aGeneratedKeysCB);
      }
      finally
      {
        StreamHelper.close (aStatement);
      }
    };
    return _executeInConnection (aWithConnectionCB, aExtraExCB);
  }

  protected final void withTimingDo (@NonNull final String sDescription,
                                     @NonNull final IThrowingRunnable <SQLException> aRunnable) throws SQLException
  {
    final StopWatch aSW = StopWatch.createdStarted ();
    try
    {
      aRunnable.run ();
    }
    finally
    {
      final Duration aDuration = aSW.stopAndGetDuration ();
      if (isExecutionWarnDurationEnabled ())
      {
        if (aDuration.compareTo (m_aExecutionWarnDuration) > 0)
          onExecutionTimeExceeded ("DB execution " + sDescription, aDuration);
      }
      else
      {
        if (LOGGER.isTraceEnabled ())
          LOGGER.trace ("DB execution " + sDescription + " took " + aDuration.toString ());
      }
    }
  }

  @NonNull
  protected final ESuccess withPreparedStatementDo (@NonNull final String sSQL,
                                                    @NonNull final IPreparedStatementDataProvider aPSDP,
                                                    @NonNull final IWithPreparedStatementCallback aPSCallback,
                                                    @Nullable final IUpdatedRowCountCallback aUpdatedRowCountCB,
                                                    @Nullable final IGeneratedKeysCallback aGeneratedKeysCB,
                                                    @Nullable final IExceptionCallback <? super Exception> aExtraExCB)
  {
    return withPreparedStatementDo (sSQL,
                                    aPSDP,
                                    aPSCallback,
                                    aUpdatedRowCountCB,
                                    null,
                                    aGeneratedKeysCB,
                                    aExtraExCB);
  }

  /**
   * Execute a prepared statement in a connection.
   *
   * @param sSQL
   *        The SQL to execute. May not be <code>null</code>.
   * @param aPSDP
   *        The data provider for the prepared statement. May not be <code>null</code>.
   * @param aPSCallback
   *        The callback that executes the prepared statement. May not be <code>null</code>.
   * @param aUpdatedRowCountCB
   *        An optional callback to retrieve the updated row count. May be <code>null</code>.
   * @param aGeneratedKeyColumnNames
   *        The names of the columns that are returned as generated keys. If <code>null</code> or
   *        empty, the driver decides which columns are returned (e.g. PostgreSQL returns all
   *        columns and Oracle returns the ROWID). May be <code>null</code>.
   * @param aGeneratedKeysCB
   *        An optional callback to retrieve the generated keys. May be <code>null</code>.
   * @param aExtraExCB
   *        Per-call Exception callback. May be <code>null</code>.
   * @return {@link ESuccess} and never <code>null</code>.
   * @since 8.5.5
   */
  @NonNull
  protected final ESuccess withPreparedStatementDo (@NonNull final String sSQL,
                                                    @NonNull final IPreparedStatementDataProvider aPSDP,
                                                    @NonNull final IWithPreparedStatementCallback aPSCallback,
                                                    @Nullable final IUpdatedRowCountCallback aUpdatedRowCountCB,
                                                    @Nullable final String [] aGeneratedKeyColumnNames,
                                                    @Nullable final IGeneratedKeysCallback aGeneratedKeysCB,
                                                    @Nullable final IExceptionCallback <? super Exception> aExtraExCB)
  {
    final IWithConnectionCallback aWithConnectionCB = aConnection -> {
      final long nSQLStatementID = COUNTER_SQL_STATEMENT.incrementAndGet ();
      final String sWhat = "PreparedStatement [" +
                           nSQLStatementID +
                           "] <" +
                           sSQL +
                           "> with " +
                           aPSDP.getValueCount () +
                           " values";
      if (m_bDebugSQLStatements)
        debugLog ("Will execute " + sWhat);

      final IThrowingSpanConsumer <SQLException> aStatementRunner = aSpan -> {
        final boolean bHasKeyColumnNames = aGeneratedKeyColumnNames != null && aGeneratedKeyColumnNames.length > 0;
        try (final PreparedStatement aPS = bHasKeyColumnNames ? aConnection.prepareStatement (sSQL,
                                                                                              aGeneratedKeyColumnNames)
                                                              : aConnection.prepareStatement (sSQL,
                                                                                              Statement.RETURN_GENERATED_KEYS))
        {
          // Handle by JDBC driver
          // Oracle counts incorrectly
          if (false)
            if (aPS.getParameterMetaData ().getParameterCount () != aPSDP.getValueCount ())
            {
              throw new IllegalArgumentException ("parameter count (" +
                                                  aPS.getParameterMetaData ().getParameterCount () +
                                                  ") does not match passed column name count (" +
                                                  aPSDP.getValueCount () +
                                                  ")");
            }

          // assign values
          int nIndex = 1;
          for (final Object aArg : aPSDP.getObjectValues ())
          {
            if (aArg instanceof final DBTimestampUTC aTimestampUTC)
            {
              // Independent of the default time zone of the JVM
              aPS.setTimestamp (nIndex++, aTimestampUTC.getAsTimestamp (), DBTimestampUTC.createUTCCalendar ());
            }
            else
              aPS.setObject (nIndex++, aArg);
          }

          // call callback
          aPSCallback.run (aPS, aSpan);

          // Updated row count callback present?
          if (aUpdatedRowCountCB != null)
          {
            try
            {
              // throws an Exception if not supported
              aUpdatedRowCountCB.setUpdatedRowCount (aPS.getLargeUpdateCount ());
            }
            catch (final Exception ex)
            {
              // Use "int" return instead
              aUpdatedRowCountCB.setUpdatedRowCount (aPS.getUpdateCount ());
            }

            final long nUpdatedRows = aUpdatedRowCountCB.getUpdatedRowCount ();
            if (nUpdatedRows >= 0)
              aSpan.setAttribute (CDBTelemetry.ATTR_JDBC_UPDATED_ROWS, nUpdatedRows);
          }

          // retrieve generated keys?
          if (aGeneratedKeysCB != null)
            handleGeneratedKeys (aPS.getGeneratedKeys (), aGeneratedKeysCB);
        }
      };
      withTimingDo (sWhat,
                    () -> DBExecutorTelemetry.withStatementDo (m_bTelemetry,
                                                               m_eDBSystemType,
                                                               sSQL,
                                                               m_bTelemetrySQLText,
                                                               true,
                                                               aPSDP.getValueCount (),
                                                               aStatementRunner));
    };
    return _executeInConnection (aWithConnectionCB, aExtraExCB);
  }

  @NonNull
  public ESuccess executeStatement (@NonNull final String sSQL)
  {
    return executeStatement (sSQL, null, null);
  }

  @NonNull
  public ESuccess executeStatement (@NonNull final String sSQL,
                                    @Nullable final IGeneratedKeysCallback aGeneratedKeysCB,
                                    @Nullable final IExceptionCallback <? super Exception> aExtraExCB)
  {
    return withStatementDo (aStatement -> {
      final long nSQLStatementID = COUNTER_SQL_STATEMENT.incrementAndGet ();
      final String sWhat = "Statement [" + nSQLStatementID + "] <" + sSQL + ">";
      if (m_bDebugSQLStatements)
        debugLog ("Will execute " + sWhat);

      withTimingDo (sWhat,
                    () -> DBExecutorTelemetry.withStatementDo (m_bTelemetry,
                                                               m_eDBSystemType,
                                                               sSQL,
                                                               m_bTelemetrySQLText,
                                                               false,
                                                               -1,
                                                               aSpan -> aStatement.execute (sSQL,
                                                                                         aGeneratedKeysCB != null ? Statement.RETURN_GENERATED_KEYS
                                                                                                                  : Statement.NO_GENERATED_KEYS)));
    }, aGeneratedKeysCB, aExtraExCB);
  }

  @NonNull
  public ESuccess executePreparedStatement (@NonNull final String sSQL,
                                            @NonNull final IPreparedStatementDataProvider aPSDP)
  {
    return executePreparedStatement (sSQL, aPSDP, null, null, null);
  }

  @NonNull
  public ESuccess executePreparedStatement (@NonNull final String sSQL,
                                            @NonNull final IPreparedStatementDataProvider aPSDP,
                                            @Nullable final IUpdatedRowCountCallback aURWCC,
                                            @Nullable final IGeneratedKeysCallback aGeneratedKeysCB,
                                            @Nullable final IExceptionCallback <? super Exception> aExtraExCB)
  {
    return withPreparedStatementDo (sSQL,
                                    aPSDP,
                                    (aPreparedStatement, aSpan) -> aPreparedStatement.execute (),
                                    aURWCC,
                                    aGeneratedKeysCB,
                                    aExtraExCB);
  }

  /**
   * Execute a prepared statement and return the generated key.
   *
   * @param sSQL
   *        The SQL to execute. May not be <code>null</code>.
   * @param aPSDP
   *        The data provider for the prepared statement. May not be <code>null</code>.
   * @param aExtraExCB
   *        An additional exception callback for this execution only.
   * @return <code>null</code> if the execution failed (see exception handler) and no key was
   *         created, or a non-<code>null</code> key.
   */
  @NonNull
  public Object executePreparedStatementAndGetGeneratedKey (@NonNull final String sSQL,
                                                            @NonNull final IPreparedStatementDataProvider aPSDP,
                                                            @Nullable final IExceptionCallback <? super Exception> aExtraExCB)
  {
    final GetSingleGeneratedKeyCallback aCB = new GetSingleGeneratedKeyCallback ();
    if (executePreparedStatement (sSQL, aPSDP, null, aCB, aExtraExCB).isFailure ())
      return null;
    return aCB.getGeneratedKey ();
  }

  /**
   * Perform an INSERT or UPDATE statement.
   *
   * @param sSQL
   *        SQL to execute.
   * @param aPSDP
   *        The prepared statement provider.
   * @return The number of modified/inserted rows or {@link IUpdatedRowCountCallback#NOT_INITIALIZED}
   *         in case of an error.
   */
  public long insertOrUpdateOrDelete (@NonNull final String sSQL, @NonNull final IPreparedStatementDataProvider aPSDP)
  {
    return insertOrUpdateOrDelete (sSQL, aPSDP, null, null);
  }

  /**
   * Perform an INSERT or UPDATE statement.
   *
   * @param sSQL
   *        SQL to execute.
   * @param aPSDP
   *        The prepared statement provider.
   * @param aGeneratedKeysCB
   *        An optional callback to retrieve eventually generated values. May be <code>null</code>.
   * @param aExtraExCB
   *        Per-call Exception callback. May be <code>null</code>.
   * @return The number of modified/inserted rows or {@link IUpdatedRowCountCallback#NOT_INITIALIZED}
   *         in case of an error.
   */
  public long insertOrUpdateOrDelete (@NonNull final String sSQL,
                                      @NonNull final IPreparedStatementDataProvider aPSDP,
                                      @Nullable final IGeneratedKeysCallback aGeneratedKeysCB,
                                      @Nullable final IExceptionCallback <? super Exception> aExtraExCB)
  {
    return insertOrUpdateOrDelete (sSQL, aPSDP, null, aGeneratedKeysCB, aExtraExCB);
  }

  /**
   * Perform an INSERT or UPDATE statement.
   *
   * @param sSQL
   *        SQL to execute.
   * @param aPSDP
   *        The prepared statement provider.
   * @param aGeneratedKeyColumnNames
   *        The names of the columns that are returned as generated keys. If <code>null</code> or
   *        empty, the driver decides which columns are returned (e.g. PostgreSQL returns all
   *        columns and Oracle returns the ROWID). May be <code>null</code>.
   * @param aGeneratedKeysCB
   *        An optional callback to retrieve eventually generated values. May be <code>null</code>.
   * @param aExtraExCB
   *        Per-call Exception callback. May be <code>null</code>.
   * @return The number of modified/inserted rows or {@link IUpdatedRowCountCallback#NOT_INITIALIZED}
   *         in case of an error.
   * @since 8.5.5
   */
  public long insertOrUpdateOrDelete (@NonNull final String sSQL,
                                      @NonNull final IPreparedStatementDataProvider aPSDP,
                                      @Nullable final String [] aGeneratedKeyColumnNames,
                                      @Nullable final IGeneratedKeysCallback aGeneratedKeysCB,
                                      @Nullable final IExceptionCallback <? super Exception> aExtraExCB)
  {
    // We need this wrapper because the anonymous inner class cannot change
    // variables in outer scope.
    final IUpdatedRowCountCallback aURCCB = new UpdatedRowCountCallback ();
    if (withPreparedStatementDo (sSQL,
                                 aPSDP,
                                 (aPreparedStatement, aSpan) -> aPreparedStatement.execute (),
                                 aURCCB,
                                 aGeneratedKeyColumnNames,
                                 aGeneratedKeysCB,
                                 aExtraExCB).isFailure ())
    {
      // E.g. the generated keys could not be retrieved or the commit failed, so
      // the update count may not reflect the persisted state
      return IUpdatedRowCountCallback.NOT_INITIALIZED;
    }
    return aURCCB.getUpdatedRowCount ();
  }

  public static final class CountAndKey
  {
    private final long m_nUpdateCount;
    private final Object m_aGeneratedKey;

    public CountAndKey (@Nonnegative final long nUpdateCount, @Nullable final Object aGeneratedKey)
    {
      m_nUpdateCount = nUpdateCount;
      m_aGeneratedKey = aGeneratedKey;
    }

    @Nonnegative
    public long getUpdateCount ()
    {
      return m_nUpdateCount;
    }

    public boolean isUpdateCountUsable ()
    {
      return m_nUpdateCount != IUpdatedRowCountCallback.NOT_INITIALIZED;
    }

    @Nullable
    public Object getGeneratedKey ()
    {
      return m_aGeneratedKey;
    }

    public boolean hasGeneratedKey ()
    {
      return m_aGeneratedKey != null;
    }
  }

  @NonNull
  public CountAndKey insertOrUpdateAndGetGeneratedKey (@NonNull final String sSQL,
                                                       @NonNull final IPreparedStatementDataProvider aPSDP,
                                                       @Nullable final IExceptionCallback <? super Exception> aExtraExCB)
  {
    final GetSingleGeneratedKeyCallback aCB = new GetSingleGeneratedKeyCallback ();
    final long nUpdateCount = insertOrUpdateOrDelete (sSQL, aPSDP, aCB, aExtraExCB);
    return new CountAndKey (nUpdateCount,
                            nUpdateCount != IUpdatedRowCountCallback.NOT_INITIALIZED ? aCB.getGeneratedKey () : null);
  }

  /**
   * Perform an INSERT statement and return the value of the provided generated key column. In
   * contrast to {@link #insertOrUpdateAndGetGeneratedKey(String, IPreparedStatementDataProvider,
   * IExceptionCallback)} this works independent of the database system, because the driver is asked
   * for exactly this column.
   *
   * @param sSQL
   *        SQL to execute. May not be <code>null</code>.
   * @param aPSDP
   *        The prepared statement provider. May not be <code>null</code>.
   * @param sGeneratedKeyColumnName
   *        The name of the generated key column (e.g. <code>id</code>). May neither be
   *        <code>null</code> nor empty.
   * @param aExtraExCB
   *        Per-call Exception callback. May be <code>null</code>.
   * @return The update count and the generated key. Never <code>null</code>.
   * @since 8.5.5
   */
  @NonNull
  public CountAndKey insertOrUpdateAndGetGeneratedKey (@NonNull final String sSQL,
                                                       @NonNull final IPreparedStatementDataProvider aPSDP,
                                                       @NonNull @Nonempty final String sGeneratedKeyColumnName,
                                                       @Nullable final IExceptionCallback <? super Exception> aExtraExCB)
  {
    ValueEnforcer.notEmpty (sGeneratedKeyColumnName, "GeneratedKeyColumnName");

    final GetSingleGeneratedKeyCallback aCB = new GetSingleGeneratedKeyCallback ();
    final long nUpdateCount = insertOrUpdateOrDelete (sSQL,
                                                      aPSDP,
                                                      new String [] { sGeneratedKeyColumnName },
                                                      aCB,
                                                      aExtraExCB);
    return new CountAndKey (nUpdateCount,
                            nUpdateCount != IUpdatedRowCountCallback.NOT_INITIALIZED ? aCB.getGeneratedKey () : null);
  }

  @Nullable
  private static String _clobToString (@Nullable final Clob aClob) throws SQLException
  {
    // A SQL NULL stays null and is not turned into an empty string
    if (aClob == null)
      return null;

    // Check conversion possibility
    final long nClobLength = aClob.length ();
    if (nClobLength > Integer.MAX_VALUE)
    {
      throw new SQLException ("The contained CLOB is larger than 2GB (" +
                              nClobLength +
                              " chars) and therefore cannot be converted to a String");
    }

    // length was ensured previously
    final StringBuilder aSB = new StringBuilder ((int) nClobLength);
    try (final Reader aReader = aClob.getCharacterStream ();
         final NonBlockingBufferedReader aBufferedReader = new NonBlockingBufferedReader (aReader))
    {
      int ch;
      while ((ch = aBufferedReader.read ()) > -1)
        aSB.append ((char) ch);
    }
    catch (final IOException ex)
    {
      throw new SQLException ("Could not convert CLOB to String", ex);
    }
    return aSB.toString ();
  }

  /**
   * Iterate the passed result set, collect all values of a single result row, and call the callback
   * for each row of result objects.
   *
   * @param aRS
   *        The result set to iterate.
   * @param aCallback
   *        The callback to be invoked for each row.
   * @return The number of result rows. Always &ge; 0
   * @throws SQLException
   *         on error
   */
  @Nonnegative
  protected static final long iterateResultSet (@WillClose final ResultSet aRS,
                                                @NonNull final IResultSetRowCallback aCallback) throws SQLException
  {
    try
    {
      // Get column names
      final ResultSetMetaData aRSMD = aRS.getMetaData ();
      final int nCols = aRSMD.getColumnCount ();
      final String [] aColumnNames = new String [nCols];
      final int [] aColumnTypes = new int [nCols];
      for (int i = 1; i <= nCols; ++i)
      {
        aColumnNames[i - 1] = aRSMD.getColumnName (i).intern ();
        aColumnTypes[i - 1] = aRSMD.getColumnType (i);
      }
      // create object once for all rows
      final DBResultRow aRow = new DBResultRow (nCols);
      // Used for all TIMESTAMP columns of this result set
      final Calendar aUTCCalendar = DBTimestampUTC.createUTCCalendar ();

      // for all result set elements
      long nResultRows = 0;
      while (aRS.next ())
      {
        nResultRows++;

        // fill result row
        aRow.internalClear ();
        for (int i = 1; i <= nCols; ++i)
        {
          Object aColumnValue = aRS.getObject (i);
          Timestamp aUTCTimestamp = null;
          if (aColumnTypes[i - 1] == Types.CLOB)
          {
            // Special CLOB handling
            aColumnValue = _clobToString ((java.sql.Clob) aColumnValue);
          }
          else
            if (aColumnTypes[i - 1] == Types.TIMESTAMP && aColumnValue != null)
            {
              // Additionally read it as UTC, as stored with DBTimestampUTC
              aUTCTimestamp = aRS.getTimestamp (i, aUTCCalendar);
            }
          aRow.internalAdd (new DBResultField (aColumnNames[i - 1], aColumnTypes[i - 1], aColumnValue, aUTCTimestamp));
        }
        // handle result row
        aCallback.accept (aRow);
      }
      return nResultRows;
    }
    finally
    {
      aRS.close ();
    }
  }

  /**
   * Perform an SQL query that does not contain any parameters.
   *
   * @param sSQL
   *        The SQL to query. May neither be <code>null</code> nor empty.
   * @param aResultItemCallback
   *        The result item callback to be invoked. May not be <code>null</code>.
   * @return {@link ESuccess} and never <code>null</code>.
   */
  @NonNull
  public ESuccess queryAll (@NonNull @Nonempty final String sSQL,
                            @NonNull final IResultSetRowCallback aResultItemCallback)
  {
    ValueEnforcer.notEmpty (sSQL, "SQL");
    ValueEnforcer.notNull (aResultItemCallback, "aResultItemCallbackSQL");

    return withStatementDo (aStatement -> {
      final long nSQLStatementID = COUNTER_SQL_STATEMENT.incrementAndGet ();
      final String sWhat = "Query [" + nSQLStatementID + "] <" + sSQL + ">";
      if (m_bDebugSQLStatements)
        debugLog ("Will execute " + sWhat);

      withTimingDo (sWhat,
                    () -> DBExecutorTelemetry.withStatementDo (m_bTelemetry,
                                                               m_eDBSystemType,
                                                               sSQL,
                                                               m_bTelemetrySQLText,
                                                               false,
                                                               -1,
                                                               aSpan -> {
                                                                 final ResultSet aResultSet = aStatement.executeQuery (sSQL);
                                                                 final long nResultRows = iterateResultSet (aResultSet,
                                                                                                            aResultItemCallback);
                                                                 aSpan.setAttribute (CDBTelemetry.ATTR_DB_RESPONSE_RETURNED_ROWS,
                                                                                     nResultRows);

                                                                 if (m_bDebugSQLStatements)
                                                                   debugLog ("  Found " +
                                                                             nResultRows +
                                                                             " result " +
                                                                             (nResultRows == 1 ? "row" : "rows") +
                                                                             " [" +
                                                                             nSQLStatementID +
                                                                             "]");
                                                               }));
    }, (IGeneratedKeysCallback) null, null);
  }

  /**
   * Perform an SQL query that does contains parameters to be filled with the provided
   * {@link IPreparedStatementDataProvider}.
   *
   * @param sSQL
   *        The SQL to query. May neither be <code>null</code> nor empty.
   * @param aPSDP
   *        The data provider for the SQL statement. May not be <code>null</code>.
   * @param aResultItemCallback
   *        The result item callback to be invoked. May not be <code>null</code>.
   * @return {@link ESuccess} and never <code>null</code>.
   */
  @NonNull
  public ESuccess queryAll (@NonNull @Nonempty final String sSQL,
                            @NonNull final IPreparedStatementDataProvider aPSDP,
                            @NonNull final IResultSetRowCallback aResultItemCallback)
  {
    ValueEnforcer.notEmpty (sSQL, "SQL");
    ValueEnforcer.notNull (aPSDP, "PreparedStatementDataProvider");
    ValueEnforcer.notNull (aResultItemCallback, "aResultItemCallbackSQL");

    return withPreparedStatementDo (sSQL, aPSDP, (aPreparedStatement, aSpan) -> {
      final ResultSet aResultSet = aPreparedStatement.executeQuery ();
      final long nResultRows = iterateResultSet (aResultSet, aResultItemCallback);
      aSpan.setAttribute (CDBTelemetry.ATTR_DB_RESPONSE_RETURNED_ROWS, nResultRows);

      if (m_bDebugSQLStatements)
        debugLog ("  Found " + nResultRows + " result " + (nResultRows == 1 ? "row" : "rows"));
    }, (IUpdatedRowCountCallback) null, (IGeneratedKeysCallback) null, null);
  }

  /**
   * Query a list of 0-n rows with an SQL script without parameters.
   *
   * @param sSQL
   *        The SQL to query. May neither be <code>null</code> nor empty.
   * @return <code>null</code> in case of error (see the provided exception handler) or a
   *         non-<code>null</code> but maybe empty list if querying was successful.
   */
  @Nullable
  public ICommonsList <DBResultRow> queryAll (@NonNull @Nonempty final String sSQL)
  {
    final ICommonsList <DBResultRow> aAllResultRows = new CommonsArrayList <> ();
    if (queryAll (sSQL, aCurrentObject -> {
      if (aCurrentObject != null)
      {
        // We need to clone the object!
        aAllResultRows.add (aCurrentObject.getClone ());
      }
    }).isFailure ())
      return null;
    return aAllResultRows;
  }

  /**
   * Query a list of 0-n rows with an SQL script with parameters.
   *
   * @param sSQL
   *        The SQL to query. May neither be <code>null</code> nor empty.
   * @param aPSDP
   *        The data provider for the SQL statement. May not be <code>null</code>.
   * @return <code>null</code> in case of error (see the provided exception handler) or a
   *         non-<code>null</code> but maybe empty list if querying was successful.
   */
  @Nullable
  public ICommonsList <DBResultRow> queryAll (@NonNull @Nonempty final String sSQL,
                                              @NonNull final IPreparedStatementDataProvider aPSDP)
  {
    final ICommonsList <DBResultRow> aAllResultRows = new CommonsArrayList <> ();
    if (queryAll (sSQL, aPSDP, aCurrentObject -> {
      if (aCurrentObject != null)
      {
        // We need to clone the object!
        aAllResultRows.add (aCurrentObject.getClone ());
      }
    }).isFailure ())
      return null;
    return aAllResultRows;
  }

  /**
   * Query a a single result row with an SQL script without parameters.
   *
   * @param sSQL
   *        The SQL to query. May neither be <code>null</code> nor empty.
   * @param aConsumer
   *        The consumer to be invoked with the result row. May not be <code>null</code>. This is
   *        necessary to differentiate a <code>null</code>-result was a "not found" or "a DB error".
   *        The consumer is only invoked if no exception occurred.
   * @return {@link ESuccess} and never <code>null</code>.
   */
  @NonNull
  public ESuccess querySingle (@NonNull @Nonempty final String sSQL,
                               @NonNull final Consumer <? super DBResultRow> aConsumer)
  {
    final ICommonsList <DBResultRow> aList = queryAll (sSQL);
    if (aList == null)
      return ESuccess.FAILURE;

    if (aList.size () > 1)
      LOGGER.warn ("The query '" + sSQL + "' returned " + aList.size () + " results but only the first one is used.");
    // No need to clone again - already cloned
    aConsumer.accept (aList.getFirstOrNull ());
    return ESuccess.SUCCESS;
  }

  /**
   * Query a a single result row with an SQL script with parameters.
   *
   * @param sSQL
   *        The SQL to query. May neither be <code>null</code> nor empty.
   * @param aPSDP
   *        The data provider for the SQL statement. May not be <code>null</code>.
   * @param aConsumer
   *        The consumer to be invoked with the result row. May not be <code>null</code>. This is
   *        necessary to differentiate a <code>null</code>-result was a "not found" or "a DB error".
   *        The consumer is only invoked if no exception occurred.
   * @return {@link ESuccess} and never <code>null</code>.
   */
  @NonNull
  public ESuccess querySingle (@NonNull @Nonempty final String sSQL,
                               @NonNull final IPreparedStatementDataProvider aPSDP,
                               @NonNull final Consumer <? super DBResultRow> aConsumer)
  {
    final ICommonsList <DBResultRow> aList = queryAll (sSQL, aPSDP);
    if (aList == null)
      return ESuccess.FAILURE;

    if (aList.size () > 1)
      LOGGER.warn ("The query '" + sSQL + "' returned " + aList.size () + " results but only the first one is used.");
    // No need to clone again - already cloned
    aConsumer.accept (aList.getFirstOrNull ());
    return ESuccess.SUCCESS;
  }

  @CheckForSigned
  public long queryCount (@NonNull final String sSQL)
  {
    final Wrapper <DBResultRow> ret = new Wrapper <> ();
    querySingle (sSQL, ret::set);
    return ret.isNotSet () ? CGlobal.ILLEGAL_UINT : ((Number) ret.get ().getValue (0)).longValue ();
  }

  @CheckForSigned
  public long queryCount (@NonNull final String sSQL, @NonNull final IPreparedStatementDataProvider aPSDP)
  {
    final Wrapper <DBResultRow> ret = new Wrapper <> ();
    querySingle (sSQL, aPSDP, ret::set);
    return ret.isNotSet () ? CGlobal.ILLEGAL_UINT : ((Number) ret.get ().getValue (0)).longValue ();
  }

  @Override
  public String toString ()
  {
    return new ToStringGenerator (this).append ("ConnectionProvider", m_aConnectionProvider)
                                       .append ("ExceptionCalbacks", m_aExceptionCallbacks)
                                       .append ("ConnectionExecutor", m_aConnectionExecutor)
                                       .append ("ExecutionDurationWarn", m_aExecutionWarnDuration)
                                       .append ("TransactionLevel", m_aTransactionLevel)
                                       .append ("DebugConnections", m_bDebugConnections)
                                       .append ("DebugTransactions", m_bDebugTransactions)
                                       .append ("DebugSQLStatements", m_bDebugSQLStatements)
                                       .appendIfNotNull ("DBSystemType", m_eDBSystemType)
                                       .append ("Telemetry", m_bTelemetry)
                                       .append ("TelemetrySQLText", m_bTelemetrySQLText)
                                       .getToString ();
  }
}
