package net.microfalx.argus.api;

import com.esotericsoftware.kryo.DefaultSerializer;
import com.esotericsoftware.kryo.Kryo;
import com.esotericsoftware.kryo.Serializer;
import com.esotericsoftware.kryo.io.Input;
import com.esotericsoftware.kryo.io.Output;
import lombok.Getter;
import lombok.ToString;
import lombok.With;
import lombok.extern.slf4j.Slf4j;
import net.microfalx.lang.*;
import net.microfalx.metrics.Metrics;
import net.microfalx.metrics.statistics.MutableStatisticalSummary;
import net.microfalx.metrics.statistics.TimeWindowStatisticalSummary;
import net.microfalx.metrics.statistics.TrendStatisticalSummary;

import javax.crypto.AEADBadTagException;
import javax.crypto.BadPaddingException;
import javax.crypto.NoSuchPaddingException;
import javax.naming.NameNotFoundException;
import javax.naming.ServiceUnavailableException;
import javax.naming.directory.NoSuchAttributeException;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLKeyException;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLProtocolException;
import javax.security.auth.login.AccountException;
import javax.security.auth.login.AccountExpiredException;
import javax.security.auth.login.AccountLockedException;
import javax.security.auth.login.AccountNotFoundException;
import javax.security.auth.login.CredentialException;
import javax.security.auth.login.CredentialExpiredException;
import javax.security.auth.login.CredentialNotFoundException;
import javax.security.auth.login.FailedLoginException;
import javax.security.auth.login.LoginException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.InvalidClassException;
import java.io.InvalidObjectException;
import java.io.NotSerializableException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.OptionalDataException;
import java.io.StreamCorruptedException;
import java.io.UTFDataFormatException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.UndeclaredThrowableException;
import java.net.*;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.net.http.WebSocketHandshakeException;
import java.nio.BufferOverflowException;
import java.nio.BufferUnderflowException;
import java.nio.channels.AsynchronousCloseException;
import java.nio.channels.ClosedByInterruptException;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.FileLockInterruptionException;
import java.nio.channels.InterruptedByTimeoutException;
import java.nio.channels.NotYetConnectedException;
import java.nio.channels.OverlappingFileLockException;
import java.nio.channels.UnresolvedAddressException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.IllegalCharsetNameException;
import java.nio.charset.MalformedInputException;
import java.nio.charset.UnmappableCharacterException;
import java.nio.charset.UnsupportedCharsetException;
import java.nio.file.AccessDeniedException;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemNotFoundException;
import java.nio.file.InvalidPathException;
import java.nio.file.NoSuchFileException;
import java.nio.file.NotDirectoryException;
import java.nio.file.NotLinkException;
import java.nio.file.ProviderNotFoundException;
import java.nio.file.ReadOnlyFileSystemException;
import java.security.InvalidKeyException;
import java.security.KeyStoreException;
import java.security.NoSuchAlgorithmException;
import java.security.NoSuchProviderException;
import java.security.SignatureException;
import java.security.UnrecoverableKeyException;
import java.security.cert.CertPathValidatorException;
import java.security.cert.CertificateException;
import java.security.cert.CertificateExpiredException;
import java.security.cert.CertificateNotYetValidException;
import java.sql.SQLDataException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.sql.SQLInvalidAuthorizationSpecException;
import java.sql.SQLNonTransientConnectionException;
import java.sql.SQLNonTransientException;
import java.sql.SQLRecoverableException;
import java.sql.SQLSyntaxErrorException;
import java.sql.SQLTimeoutException;
import java.sql.SQLTransactionRollbackException;
import java.sql.SQLTransientConnectionException;
import java.sql.SQLTransientException;
import java.time.DateTimeException;
import java.time.format.DateTimeParseException;
import java.time.temporal.UnsupportedTemporalTypeException;
import java.util.*;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.jar.JarException;
import java.util.regex.PatternSyntaxException;
import java.util.zip.DataFormatException;
import java.util.zip.ZipException;

import static net.microfalx.argus.api.Failure.Type.INTERNAL_ERROR;
import static net.microfalx.lang.ArgumentUtils.requireNonNull;
import static net.microfalx.lang.CollectionUtils.immutableMap;

/**
 * A class which represents a failure description in the application. It contains information about the type of failure and the associated exception (if any).
 * This class can be used to encapsulate failure information and provide a standardized way to handle failures across the application.
 */
@SuppressWarnings("LombokGetterMayBeUsed")
@Slf4j
@Getter
@ToString
@DefaultSerializer(Failure.KryoSerializer.class)
public final class Failure {

    private static final Map<Class<? extends Throwable>, Type> exceptionTypes = new ConcurrentHashMap<>();
    private static final Map<Class<? extends Throwable>, Type> exceptionSubTypes = new ConcurrentHashMap<>();
    private static final Collection<TypeExtractor> extractors = new CopyOnWriteArrayList<>();
    private static final Collection<String> ignorePackages = new ArrayList<>();
    private static final Metrics METRICS = Metrics.of("Failure");
    private static final Metrics MISSING = METRICS.withGroup("Missing");
    private static final Metrics MAPPED = METRICS.withGroup("Mapped");
    private static final Metrics FAILURE_BY_EXCEPTION = METRICS.withGroup("Exception");
    private static final Metrics FAILURE_BY_EXCEPTION_WARN = FAILURE_BY_EXCEPTION.withGroup("Warn");
    private static final Metrics FAILURE_BY_EXCEPTION_ERROR = FAILURE_BY_EXCEPTION.withGroup("Error");
    private static final Metrics FAILURE_BY_TYPE = METRICS.withGroup("Type");
    private static final Metrics FAILURE_BY_TYPE_WARN = FAILURE_BY_TYPE.withGroup("Warn");
    private static final Metrics FAILURE_BY_TYPE_ERROR = FAILURE_BY_TYPE.withGroup("Error");

    private static final Map<Class<? extends Throwable>, Counts> exceptionCounts = new ConcurrentHashMap<>();
    private static final Map<Type, Counts> typeCounts = new ConcurrentHashMap<>();

    private static final Map<Type, TrendStatisticalSummary> typeWarningsTrend = new ConcurrentHashMap<>();
    private static final Map<Type, TrendStatisticalSummary> typeErrorsTrend = new ConcurrentHashMap<>();

    /**
     * The type of failure, which categorizes the nature of the failure (e.g., connectivity issues, authentication failures, etc).
     */
    private final Type type;

    /**
     * The exception associated with the failure, which provides more details about the failure. This can be null if there is no specific exception associated with the failure.
     */
    private final Throwable throwable;

    /**
     * Holds the severity of the failure, which indicates how critical the failure is (e.g., warning, error).
     * This can be used to determine how to handle the failure in the application.
     */
    @With
    private final Severity severity;

    /**
     * Returns the failure description by looking into the call stack. It tries to extract <code>Failure.Type</code> using custom
     *
     * @param throwable the exception to examine
     * @return a non-null instance
     */
    public static Failure of(Throwable throwable) {
        if (throwable == null) return new Failure(INTERNAL_ERROR, null, Severity.ERROR);
        return new Failure(getType(throwable), throwable, Severity.ERROR);
    }

    private Failure(Type type, Throwable throwable, Severity severity) {
        this.type = type;
        this.throwable = throwable;
        this.severity = severity;
    }

    /**
     * Returns a friendly name of the root cause exception. If there is no exception, it returns "N/A".
     *
     * @return a non-null instance
     * @see ExceptionUtils#getRootCauseName(Throwable)
     */
    public String getRootCauseName() {
        if (throwable == null) return StringUtils.NA_STRING;
        return ExceptionUtils.getRootCauseName(throwable);
    }

    /**
     * Returns the root cause message of the associated exception. If there is no exception, it returns "N/A".
     *
     * @return a non-null instance
     * @see ExceptionUtils#getRootCauseMessage(Throwable)
     */
    public String getRootCauseMessage() {
        if (throwable == null) return StringUtils.NA_STRING;
        return ExceptionUtils.getRootCauseMessage(throwable);
    }

    /**
     * Returns the root cause description.
     * <p>
     * The root cause description has the root cause message and the type of failure in parentheses.
     *
     * @return the description
     */
    public String getRootCauseDescription() {
        if (throwable == null) return StringUtils.NA_STRING;
        return ExceptionUtils.getRootCauseDescription(throwable);
    }

    /**
     * Returns whether the failure or any of its causes is of the given type.
     *
     * @param exceptionClass the exception class
     * @return {@code true} if the exception or any of its causes is of the given type, {@code false} otherwise
     * @see ExceptionUtils#contains(Throwable, Class)
     */
    public boolean contains(Class<? extends Throwable> exceptionClass) {
        if (throwable == null) return false;
        return ExceptionUtils.contains(throwable, exceptionClass);
    }

    /**
     * Returns whether the failure or any of its causes is any of the given types.
     *
     * @param exceptionClasses the exception classes
     * @return {@code true} if the exception or any of its causes is of the given types, {@code false} otherwise
     * @see ExceptionUtils#contains(Throwable, Class)
     */
    @SafeVarargs
    public final boolean contains(Class<? extends Throwable>... exceptionClasses) {
        if (throwable == null) return false;
        for (Class<? extends Throwable> exceptionClass : exceptionClasses) {
            if (ExceptionUtils.contains(throwable, exceptionClass)) return true;
        }
        return false;
    }

    /**
     * Registers the failure count.
     */
    public void register() {
        Throwable rootThrowable = ExceptionUtils.getRootCause(throwable);
        Class<? extends Throwable> exceptionClass = rootThrowable != null ? rootThrowable.getClass() : null;
        String exceptionClassName = rootThrowable != null ? ClassUtils.getCompactName(rootThrowable) : StringUtils.NA_STRING;
        String typeName = StringUtils.capitalizeWords(type.name());
        if (severity == Severity.WARNING) {
            getCounts(type).incrementWarningCount(rootThrowable);
            if (exceptionClass != null) {
                getCounts(exceptionClass).incrementWarningCount(rootThrowable);
            }
            FAILURE_BY_TYPE_WARN.count(typeName);
            FAILURE_BY_EXCEPTION_WARN.count(exceptionClassName);
            increment(typeWarningsTrend.computeIfAbsent(type, key -> new TimeWindowStatisticalSummary(Health.METRICS_WINDOW)));
        } else {
            getCounts(type).incrementErrorCount(rootThrowable);
            if (exceptionClass != null) {
                getCounts(exceptionClass).incrementErrorCount(rootThrowable);
            }
            FAILURE_BY_TYPE_ERROR.count(typeName);
            FAILURE_BY_EXCEPTION_ERROR.count(exceptionClassName);
            increment(typeErrorsTrend.computeIfAbsent(type, key -> new TimeWindowStatisticalSummary(Health.METRICS_WINDOW)));
        }
    }

    /**
     * Returns warning trends grouped by failure type.
     */
    public static Map<Type, TrendStatisticalSummary> getTypeWarningsTrend() {
        return immutableMap(typeWarningsTrend);
    }

    /**
     * Returns error trends grouped by failure type.
     */
    public static Map<Type, TrendStatisticalSummary> getTypeErrorsTrend() {
        return immutableMap(typeErrorsTrend);
    }

    /**
     * Returns warning counters grouped by exception class.
     */
    public static Map<Class<? extends Throwable>, Counts> getExceptionCounts() {
        return immutableMap(exceptionCounts);
    }

    /**
     * Returns warning counters grouped by failure type.
     */
    public static Map<Type, Counts> getTypeCounts() {
        return immutableMap(typeCounts);
    }

    /**
     * Registers a failure type associated with a specific exception.
     *
     * @param type           exception type
     * @param exceptionClass exception class
     */
    public static void registerType(Failure.Type type, Class<? extends Throwable> exceptionClass) {
        requireNonNull(type);
        requireNonNull(exceptionClass);
        LOGGER.debug("Register failure type {} for {}", type, ClassUtils.getName(exceptionClass));
        exceptionTypes.put(exceptionClass, type);
    }

    /**
     * Registers a failure type extractor.
     *
     * @param extractor the extractor
     */
    public static void registerExtractor(TypeExtractor extractor) {
        requireNonNull(extractor);
        LOGGER.debug("Register failure type extractor {}", ClassUtils.getName(extractor));
        extractors.add(extractor);
    }

    /**
     * Registers a failure type associated with all subclasses of a give exception.
     *
     * @param type           exception type
     * @param exceptionClass exception class
     */
    public static void registerSubType(Failure.Type type, Class<? extends Throwable> exceptionClass) {
        requireNonNull(type);
        requireNonNull(exceptionClass);
        LOGGER.debug("Register failure sub type {} for {}", type, ClassUtils.getName(exceptionClass));
        exceptionSubTypes.put(exceptionClass, type);
    }

    /**
     * Returns the failure type by looking into the call stack. It tries to extract <code>Failure.Type</code> using custom
     * exception type extractors, and then it falls back to per exception class exception type.
     *
     * @param throwable an exception
     * @return the failure description
     */
    public static Failure.Type getType(Throwable throwable) {
        if (throwable == null) return INTERNAL_ERROR;
        List<Throwable> throwableList = org.apache.commons.lang3.exception.ExceptionUtils.getThrowableList(throwable);
        Collections.reverse(throwableList);
        Failure.Type type = getType(throwableList, false);
        if (type == null) type = getType(throwableList, true);
        if (type == null) {
            type = INTERNAL_ERROR;
            registerMissing(throwable);
        }
        return type;
    }

    private static Failure.Type getType(Collection<Throwable> throwableList, boolean deferred) {
        for (Throwable throwable : throwableList) {
            Throwable unwrapThrowable = unwrapThrowable(throwable);
            Class<? extends Throwable> unwrapThrowableClass = unwrapThrowable.getClass();
            Failure.Type type = exceptionTypes.get(unwrapThrowableClass);
            if (type != null && type.isDeferred() == deferred && type != INTERNAL_ERROR) {
                return registerMapped(type);
            }
            type = resolveType(unwrapThrowable);
            if (type != null && type.isDeferred() == deferred && type != INTERNAL_ERROR) {
                return registerMapped(type);
            }
        }
        return null;
    }

    /**
     * Returns the real exception by unwrapping a few known JVM wrappers.
     *
     * @param throwable the exception to examine
     * @return The root cause
     */
    public static Throwable unwrapThrowable(Throwable throwable) {
        if (throwable == null) return null;
        Throwable cause = throwable;
        int iterationCount = 50;
        while (iterationCount-- > 0) {
            if (cause instanceof InvocationTargetException) {
                cause = ((InvocationTargetException) cause).getTargetException();
            } else if (cause instanceof UndeclaredThrowableException) {
                cause = ((UndeclaredThrowableException) cause).getUndeclaredThrowable();
            } else {
                return cause;
            }
        }
        return cause;
    }

    /**
     * Returns the source of the exception, which is the class name of the first element in the stack trace.
     * If the throwable is null or has no stack trace, it returns null or "N/A" respectively.
     *
     * @param throwable the exception
     * @return the source, null if the throwable is null, or "N/A" if the stack trace is empty
     */
    public static String getSourceOf(Throwable throwable) {
        if (throwable == null) return null;
        StackTraceElement[] stackTraces = throwable.getStackTrace();
        for (StackTraceElement stackTrace : stackTraces) {
            if (shouldIgnoreClass(stackTrace.getClassName())) continue;
            return ClassUtils.getCompactName(stackTrace.getClassName());
        }
        return null;
    }

    /**
     * Registers a package to be ignored when determining the source of an exception. This is useful for filtering
     * out internal or framework classes from the stack trace.
     *
     * @param packageName the package name
     */
    public static void registerPackageToIgnore(String packageName) {
        requireNonNull(packageName);
        ignorePackages.add(packageName);
    }

    public static void reset() {
        exceptionTypes.clear();
        exceptionSubTypes.clear();
        registerFailureTypes();
    }

    private static Failure.Type resolveType(Throwable throwable) {
        for (Map.Entry<Class<? extends Throwable>, Type> entry : exceptionSubTypes.entrySet()) {
            if (ClassUtils.isSubClassOf(throwable.getClass(), entry.getKey())) return entry.getValue();
        }
        for (TypeExtractor extractor : extractors) {
            Type type = extractor.resolve(throwable);
            if (type != null) return type;
        }
        return null;
    }

    private static void increment(Number value) {
        ((AtomicInteger) value).incrementAndGet();
    }

    private static void increment(TrendStatisticalSummary value) {
        ((MutableStatisticalSummary) value).add(1);
    }

    private static Counts getCounts(Class<? extends Throwable> exceptionClass) {
        return exceptionCounts.computeIfAbsent(exceptionClass, k -> new Counts(exceptionClass));
    }

    private static Counts getCounts(Type type) {
        return typeCounts.computeIfAbsent(type, k -> new Counts(type));
    }

    private static void registerMissing(Throwable throwable) {
        MISSING.count(ClassUtils.getName(throwable));
    }

    private static Failure.Type registerMapped(Failure.Type type) {
        MAPPED.count(type.name());
        return type;
    }

    private static boolean shouldIgnoreClass(String className) {
        for (String ignorePackage : ignorePackages) {
            if (className.startsWith(ignorePackage)) return true;
        }
        return false;
    }

    private static void registerExtractors() {
        registerExtractor(new IOExceptionTypeExtractor());
    }

    private static void registerFailureTypes() {
        registerType(Type.CONNECTIVITY, java.net.ConnectException.class);
        registerType(Type.CONNECTIVITY, ClosedChannelException.class);
        registerType(Type.CONNECTIVITY, ClosedByInterruptException.class);
        registerType(Type.CONNECTIVITY, javax.naming.CommunicationException.class);
        registerType(Type.CONNECTIVITY, java.rmi.ConnectException.class);
        registerType(Type.CONNECTIVITY, java.rmi.ConnectIOException.class);
        registerType(Type.CONNECTIVITY, java.rmi.UnknownHostException.class);
        registerType(Type.CONNECTIVITY, java.net.NoRouteToHostException.class);
        registerType(Type.CONNECTIVITY, UnknownHostException.class);
        registerType(Type.CONNECTIVITY, BindException.class);
        registerType(Type.CONNECTIVITY, NoRouteToHostException.class);
        registerType(Type.CONNECTIVITY, UnknownServiceException.class);
        registerType(Type.CONNECTIVITY, PortUnreachableException.class);
        registerType(Type.CONNECTIVITY, UnresolvedAddressException.class);
        registerType(Type.CONNECTIVITY, NotYetConnectedException.class);
        registerType(Type.CONNECTIVITY, SQLTransientConnectionException.class);
        registerType(Type.CONNECTIVITY, SQLNonTransientConnectionException.class);

        registerType(Type.TIMED_OUT, java.util.concurrent.TimeoutException.class);
        registerType(Type.TIMED_OUT, java.net.SocketTimeoutException.class);
        registerType(Type.TIMED_OUT, HttpTimeoutException.class);
        registerType(Type.TIMED_OUT, HttpConnectTimeoutException.class);
        registerType(Type.TIMED_OUT, InterruptedByTimeoutException.class);
        registerType(Type.TIMED_OUT, SQLTimeoutException.class);

        registerType(Type.NETWORK, InterruptedIOException.class);
        registerType(Type.NETWORK, SocketException.class);
        registerType(Type.NETWORK, ProtocolException.class);
        registerType(Type.NETWORK, HttpRetryException.class);
        registerType(Type.NETWORK, WebSocketHandshakeException.class);
        registerType(Type.NETWORK, SSLException.class);
        registerType(Type.NETWORK, SSLHandshakeException.class);
        registerType(Type.NETWORK, SSLProtocolException.class);
        registerSubType(Type.NETWORK, IOException.class);

        registerType(Type.RESOURCE_NOT_FOUND, FileNotFoundException.class);
        registerType(Type.RESOURCE_NOT_FOUND, NoSuchFileException.class);
        registerType(Type.RESOURCE_NOT_FOUND, NotDirectoryException.class);
        registerType(Type.RESOURCE_NOT_FOUND, FileSystemNotFoundException.class);
        registerType(Type.RESOURCE_NOT_FOUND, NoSuchAttributeException.class);
        registerType(Type.RESOURCE_NOT_FOUND, NameNotFoundException.class);
        registerType(Type.RESOURCE_NOT_FOUND, java.rmi.NotBoundException.class);
        registerType(Type.RESOURCE_NOT_FOUND, java.rmi.NoSuchObjectException.class);

        registerType(Type.AUTHENTICATION, javax.naming.AuthenticationException.class);
        registerType(Type.AUTHENTICATION, javax.naming.AuthenticationNotSupportedException.class);
        registerType(Type.AUTHENTICATION, javax.security.sasl.AuthenticationException.class);
        registerType(Type.AUTHENTICATION, LoginException.class);
        registerType(Type.AUTHENTICATION, FailedLoginException.class);
        registerType(Type.AUTHENTICATION, AccountException.class);
        registerType(Type.AUTHENTICATION, AccountExpiredException.class);
        registerType(Type.AUTHENTICATION, AccountLockedException.class);
        registerType(Type.AUTHENTICATION, AccountNotFoundException.class);
        registerType(Type.AUTHENTICATION, CredentialException.class);
        registerType(Type.AUTHENTICATION, CredentialExpiredException.class);
        registerType(Type.AUTHENTICATION, CredentialNotFoundException.class);
        registerType(Type.AUTHENTICATION, SQLInvalidAuthorizationSpecException.class);
        registerType(Type.AUTHENTICATION, SSLPeerUnverifiedException.class);
        registerType(Type.AUTHENTICATION, SSLKeyException.class);
        registerType(Type.AUTHENTICATION, CertificateException.class);
        registerType(Type.AUTHENTICATION, CertificateExpiredException.class);
        registerType(Type.AUTHENTICATION, CertificateNotYetValidException.class);
        registerType(Type.AUTHENTICATION, CertPathValidatorException.class);

        registerType(Type.AUTHORIZATION, AccessDeniedException.class);
        registerType(Type.AUTHORIZATION, SecurityException.class);
        registerType(Type.AUTHORIZATION, javax.naming.NoPermissionException.class);
        registerType(Type.AUTHORIZATION, java.rmi.AccessException.class);

        registerType(Type.RESOURCE_BUSY, OverlappingFileLockException.class);

        registerType(Type.OVERLOAD, RejectedExecutionException.class);

        registerType(Type.TRANSIENT_DATA_ACCESS, SQLRecoverableException.class);
        registerType(Type.TRANSIENT_DATA_ACCESS, SQLTransactionRollbackException.class);
        registerSubType(Type.TRANSIENT_DATA_ACCESS, SQLTransientException.class);

        registerType(Type.NON_TRANSIENT_DATA_ACCESS, SQLSyntaxErrorException.class);
        registerType(Type.NON_TRANSIENT_DATA_ACCESS, SQLFeatureNotSupportedException.class);
        registerSubType(Type.NON_TRANSIENT_DATA_ACCESS, SQLNonTransientException.class);

        registerType(Type.CORRUPTED_DATA, DataFormatException.class);
        registerType(Type.CORRUPTED_DATA, ZipException.class);
        registerType(Type.CORRUPTED_DATA, JarException.class);
        registerType(Type.CORRUPTED_DATA, EOFException.class);
        registerType(Type.CORRUPTED_DATA, UTFDataFormatException.class);
        registerType(Type.CORRUPTED_DATA, StreamCorruptedException.class);
        registerType(Type.CORRUPTED_DATA, InvalidClassException.class);
        registerType(Type.CORRUPTED_DATA, InvalidObjectException.class);
        registerType(Type.CORRUPTED_DATA, OptionalDataException.class);
        registerType(Type.CORRUPTED_DATA, CharacterCodingException.class);
        registerType(Type.CORRUPTED_DATA, MalformedInputException.class);
        registerType(Type.CORRUPTED_DATA, UnmappableCharacterException.class);
        registerType(Type.CORRUPTED_DATA, BufferUnderflowException.class);
        registerType(Type.CORRUPTED_DATA, BadPaddingException.class);
        registerType(Type.CORRUPTED_DATA, AEADBadTagException.class);
        registerType(Type.CORRUPTED_DATA, SignatureException.class);

        registerType(Type.ILLEGAL_INPUT, URISyntaxException.class);
        registerType(Type.ILLEGAL_INPUT, MalformedURLException.class);
        registerType(Type.ILLEGAL_INPUT, IllegalArgumentException.class);
        registerType(Type.ILLEGAL_INPUT, NumberFormatException.class);
        registerType(Type.ILLEGAL_INPUT, PatternSyntaxException.class);
        registerType(Type.ILLEGAL_INPUT, InvalidPathException.class);
        registerType(Type.ILLEGAL_INPUT, NotLinkException.class);
        registerType(Type.ILLEGAL_INPUT, DateTimeException.class);
        registerType(Type.ILLEGAL_INPUT, DateTimeParseException.class);
        registerType(Type.ILLEGAL_INPUT, UnsupportedTemporalTypeException.class);
        registerType(Type.ILLEGAL_INPUT, NoSuchElementException.class);
        registerType(Type.ILLEGAL_INPUT, InputMismatchException.class);
        registerType(Type.ILLEGAL_INPUT, IndexOutOfBoundsException.class);
        registerType(Type.ILLEGAL_INPUT, ArrayIndexOutOfBoundsException.class);
        registerType(Type.ILLEGAL_INPUT, StringIndexOutOfBoundsException.class);
        registerType(Type.ILLEGAL_INPUT, SQLDataException.class);
        registerType(Type.ILLEGAL_INPUT, javax.naming.InvalidNameException.class);
        registerType(Type.ILLEGAL_INPUT, javax.naming.directory.SchemaViolationException.class);
        registerSubType(Type.ILLEGAL_INPUT, IllegalFormatException.class);

        registerType(Type.ILLEGAL_OUTPUT, BufferOverflowException.class);
        registerType(Type.ILLEGAL_OUTPUT, NotSerializableException.class);

        registerType(Type.CONFLICT, ConcurrentModificationException.class);
        registerType(Type.CONFLICT, FileAlreadyExistsException.class);
        registerType(Type.CONFLICT, DirectoryNotEmptyException.class);
        registerType(Type.CONFLICT, SQLIntegrityConstraintViolationException.class);
        registerType(Type.CONFLICT, javax.naming.NameAlreadyBoundException.class);
        registerType(Type.CONFLICT, javax.naming.ContextNotEmptyException.class);

        registerType(Type.ABORT, InterruptedException.class);
        registerType(Type.ABORT, CancellationException.class);
        registerType(Type.ABORT, BrokenBarrierException.class);
        registerType(Type.ABORT, AsynchronousCloseException.class);
        registerType(Type.ABORT, FileLockInterruptionException.class);

        registerType(Type.CONFIGURATION, ClassNotFoundException.class);
        registerType(Type.CONFIGURATION, NoClassDefFoundError.class);
        registerType(Type.CONFIGURATION, NoSuchMethodException.class);
        registerType(Type.CONFIGURATION, NoSuchMethodError.class);
        registerType(Type.CONFIGURATION, NoSuchFieldException.class);
        registerType(Type.CONFIGURATION, NoSuchFieldError.class);
        registerType(Type.CONFIGURATION, AbstractMethodError.class);
        registerType(Type.CONFIGURATION, IncompatibleClassChangeError.class);
        registerType(Type.CONFIGURATION, UnsupportedClassVersionError.class);
        registerType(Type.CONFIGURATION, UnsatisfiedLinkError.class);
        registerType(Type.CONFIGURATION, MissingResourceException.class);
        registerType(Type.CONFIGURATION, UnsupportedCharsetException.class);
        registerType(Type.CONFIGURATION, IllegalCharsetNameException.class);
        registerType(Type.CONFIGURATION, ProviderNotFoundException.class);
        registerType(Type.CONFIGURATION, ReadOnlyFileSystemException.class);
        registerType(Type.CONFIGURATION, NoSuchAlgorithmException.class);
        registerType(Type.CONFIGURATION, NoSuchProviderException.class);
        registerType(Type.CONFIGURATION, NoSuchPaddingException.class);
        registerType(Type.CONFIGURATION, InvalidKeyException.class);
        registerType(Type.CONFIGURATION, KeyStoreException.class);
        registerType(Type.CONFIGURATION, UnrecoverableKeyException.class);
        registerType(Type.CONFIGURATION, javax.naming.ConfigurationException.class);
        registerType(Type.CONFIGURATION, javax.naming.NoInitialContextException.class);

        registerType(Type.SERVICE_UNAVAILABLE, ServiceUnavailableException.class);

        registerType(INTERNAL_ERROR, NullPointerException.class);
        registerType(INTERNAL_ERROR, ClassCastException.class);
        registerType(INTERNAL_ERROR, ArithmeticException.class);
        registerType(INTERNAL_ERROR, IllegalStateException.class);
        registerType(INTERNAL_ERROR, UnsupportedOperationException.class);
        registerType(INTERNAL_ERROR, NegativeArraySizeException.class);
        registerType(INTERNAL_ERROR, ArrayStoreException.class);
        registerType(INTERNAL_ERROR, IllegalMonitorStateException.class);
        registerType(INTERNAL_ERROR, StackOverflowError.class);
        registerType(INTERNAL_ERROR, OutOfMemoryError.class);
        registerType(INTERNAL_ERROR, AssertionError.class);
    }

    static {
        registerFailureTypes();
        registerExtractors();
    }

    /**
     * An interface for extracting the failure type from an exception. This allows for custom logic to determine the
     * failure type based on the exception, which can be useful
     */
    public interface TypeExtractor {

        /**
         * Extracts the failure type from the given exception. This method should return a non-null failure type if it can determine the type of failure
         * based on the exception, or null if it cannot determine the type.
         *
         * @param throwable the exception to examine
         * @return the failure type, or null if it cannot be determined
         */
        Type resolve(Throwable throwable);
    }

    /**
     * A severity associated with the failure.
     */
    public enum Severity {

        /**
         * A warning indicates a potential issue that should be looked into, but it does not necessarily indicate a failure.
         */
        WARNING,

        /**
         * An error indicates a failure that needs to be addressed. It represents a significant problem that has occurred in the application.
         */
        ERROR
    }

    /**
     * An enum which defines the type of failure. This is used to categorize failures and provide more context about the nature
     * of the failure. The specific types of failures can be defined based on the application's requirements, such as validation
     * errors, authentication failures, authorization failures, etc.
     */
    public enum Type {

        /**
         * A category for network accessibility failures (a service cannot be reached, etc).
         */
        CONNECTIVITY(true, true, true),

        /**
         * A category for network-related failures that are not necessarily connectivity issues, such as I/O exceptions,
         * socket exceptions, etc.
         */
        NETWORK(true, true, true),

        /**
         * A category for network/service timeout failures (it can be reached, but it doesn't respond in a timely manner).
         */
        TIMED_OUT(true, true, true),

        /**
         * A category for authentication failures (wrong credentials, cannot perform authentication, etc).
         */
        AUTHENTICATION(false, false, false),

        /**
         * A category for authorization failures (access denied, not enough privileges, etc).
         */
        AUTHORIZATION(false, false, false),

        /**
         * A category for service availability.
         */
        SERVICE_UNAVAILABLE(true, true, false),

        /**
         * A category for system capacity limits (too many requests in a given amount of time). Intended for use with rate limiting schemes.
         */
        OVERLOAD(true, true, false),

        /**
         * A category for missing resources (file, etc).
         */
        RESOURCE_NOT_FOUND(false, false, false),

        /**
         * A category for temporary unavailability of an existing resource due to resource being busy (used by another process).
         */
        RESOURCE_BUSY(true, true, false),

        /**
         * A category for temporary unavailability of a resource due to unknown causes.
         */
        RESOURCE_UNAVAILABLE(true, true, false),

        /**
         * Data access exceptions that are considered transient - where a previously failed operation might be able to succeed when the operation
         * is retried without any intervention by application-level functionality.
         */
        TRANSIENT_DATA_ACCESS(true, true, false),

        /**
         * Data access exceptions that are considered non-transient - where a retry of the same operation would fail unless the cause of the Exception
         * is corrected.
         */
        NON_TRANSIENT_DATA_ACCESS(false, false, false),

        /**
         * A category for all data corruption failures (cannot open archives & other formats, etc).
         */
        CORRUPTED_DATA(false, false, false),

        /**
         * A category for failures due to storage unavailability (file system, database storage, memory storage, etc).
         */
        INSUFFICIENT_STORAGE(true, true, false),

        /**
         * A category for failures due to application misconfiguration.
         */
        CONFIGURATION(false, false, false),

        /**
         * A category for failures due to invalid input when performing an action. It is different from <code>CORRUPTED_DATA</code> because it doesn't
         * represent data processing, just performing an action on invalid inputs. Failures could be:
         * <ul>
         * <li>failure to create an URI/URL</li>
         * <li>failure to invoke a database procedure due to illegal arguments</li>
         * <li>failure to invoke services with appropriate arguments</li>
         * </ul>
         * This failure is not recoverable without manual intervention (correcting a configuration, patching the application, etc).
         */
        ILLEGAL_INPUT(false, false, false),

        /**
         * A category for failures due to an invalid output when performing an action. This failure is not recoverable
         * without manual intervention (correcting a configuration, patching the application, etc).
         */
        ILLEGAL_OUTPUT(false, false, false),

        /**
         * A category for failures due to conflict in the request, such as an edit conflict (version conflict) or a constraint violation.
         */
        CONFLICT(false, true, false),

        /**
         * A category for "failures" which should not considered failures and they should be treated as
         * "abort/cancel current operation" and report no failure.
         */
        ABORT(false, false, false),

        /**
         * A category for "failures" which should not considered failures and they should be treated as
         * "client asks for a reset" and retried.
         */
        RESET(true, true, false),

        /**
         * A category for any other types of failures (usually bugs).
         */
        INTERNAL_ERROR(false, false, false);

        private final boolean _transient;
        private final boolean retriable;
        private final boolean deferred;

        Type(boolean _transient, boolean retriable, boolean deferred) {
            this._transient = _transient;
            this.retriable = retriable;
            this.deferred = deferred;
            if (_transient && !retriable) {
                throw new IllegalArgumentException("A transient failure should be retriable, name " + name());
            }
        }

        /**
         * Returns if the exception type indicates a failure that should be retried (using a retry policy).
         *
         * @return {@code true} if the failure should be retried, {@code false} otherwise
         */
        public boolean isRetriable() {
            return retriable;
        }

        /**
         * Returns whether the exception type indicates a failure that is transient, meaning that it might be resolved
         * without any intervention by application-level functionality, and that a retry might be successful.
         *
         * @return {@code true} if the failure is transient, {@code false} otherwise
         */
        public boolean isTransient() {
            return _transient;
        }

        /**
         * Returns whether this type of failure should be deferred after other failure types were resolved first.
         *
         * @return {@code true} if the failure should be deferred, {@code false} otherwise
         */
        public boolean isDeferred() {
            return deferred;
        }

        /**
         * Returns whether the exception type indicates a failure that is related to network issues, such as connectivity
         * problems, timeouts, or other network-related errors.
         *
         * @return {@code true} if the failure is related to network issues, {@code false} otherwise
         */
        public boolean isNetwork() {
            return this == CONNECTIVITY || this == TIMED_OUT;
        }

        /**
         * Returns whether the exception type indicates a failure that is related to security issues,
         * such as authentication or authorization failures.
         *
         * @return {@code true} if the failure is related to security issues, {@code false} otherwise
         */
        public boolean isSecurity() {
            return this == AUTHENTICATION || this == AUTHORIZATION;
        }

        @Override
        public String toString() {
            return new StringJoiner(", ", Type.class.getSimpleName() + "[", "]")
                    .add("name=" + name())
                    .add("retriable=" + retriable)
                    .add("_transient=" + _transient)
                    .toString();
        }
    }

    @Getter
    @ToString(callSuper = true)
    public static class Counts extends NamedIdentityAware<String> {

        private volatile int warningCount;
        private volatile int errorCount;
        private final Set<String> sources = new CopyOnWriteArraySet<>();

        Counts(Failure.Type type) {
            setId(type.name());
            setName(EnumUtils.toLabel(type));
        }

        Counts(Class<?> exceptionType) {
            setId(exceptionType.getName());
            setName(ClassUtils.getCompactName(exceptionType));
        }

        private synchronized void incrementWarningCount() {
            warningCount++;
        }

        private void incrementWarningCount(Throwable throwable) {
            incrementWarningCount();
            addSource(getSourceOf(throwable));
        }

        private synchronized void incrementErrorCount() {
            errorCount++;
        }

        private void incrementErrorCount(Throwable throwable) {
            incrementErrorCount();
            addSource(getSourceOf(throwable));
        }

        private void addSource(String source) {
            if (source != null) sources.add(source);
        }

    }

    static class IOExceptionTypeExtractor implements TypeExtractor {

        private static final String[] NOT_ENOUGH_SPACE_MESSAGES = new String[]{
                "There is not enough space on the disk",
                "Not enough space",
                "No space left on device",
        };

        private static final String[] RESET_MESSAGES = new String[]{
                "Connection reset by peer"
        };

        private static final String[] COMMUNICATION_MESSAGES = new String[]{

        };

        @Override
        public Type resolve(Throwable throwable) {
            if (!(throwable instanceof IOException ioException)) return null;
            String message = ioException.getMessage();
            if (message == null) return null;
            if (ObjectUtils.contains(message, NOT_ENOUGH_SPACE_MESSAGES)) return Type.INSUFFICIENT_STORAGE;
            if (ObjectUtils.contains(message, COMMUNICATION_MESSAGES)) return Type.NETWORK;
            if (ObjectUtils.contains(message, RESET_MESSAGES)) return Type.RESET;
            return null;
        }
    }

    /**
     * A Kryo serializer for failures.
     * <p>
     * Kryo cannot serialize a {@link Throwable} field by field (the JDK does not open its internals), so the
     * throwable is written with Java serialization. If the throwable (or one of its causes) is not serializable,
     * it is replaced with a {@link RuntimeException} which keeps the class name, the message and the stack trace.
     */
    public static class KryoSerializer extends Serializer<Failure> {

        public KryoSerializer() {
            setImmutable(true);
        }

        @Override
        public void write(Kryo kryo, Output output, Failure failure) {
            output.writeString(failure.type.name());
            output.writeString(failure.severity != null ? failure.severity.name() : null);
            byte[] throwable = serializeThrowable(failure.throwable);
            output.writeVarInt(throwable != null ? throwable.length : -1, false);
            if (throwable != null) output.writeBytes(throwable);
        }

        @Override
        public Failure read(Kryo kryo, Input input, Class<? extends Failure> type) {
            Type failureType = valueOf(Type.class, input.readString(), INTERNAL_ERROR);
            Severity severity = valueOf(Severity.class, input.readString(), null);
            int length = input.readVarInt(false);
            Throwable throwable = length >= 0 ? deserializeThrowable(input.readBytes(length)) : null;
            return new Failure(failureType, throwable, severity);
        }

        private static byte[] serializeThrowable(Throwable throwable) {
            if (throwable == null) return null;
            try {
                return javaSerialize(throwable);
            } catch (IOException e) {
                RuntimeException replacement = new RuntimeException(ClassUtils.getName(throwable) + ": "
                        + throwable.getMessage());
                replacement.setStackTrace(throwable.getStackTrace());
                try {
                    return javaSerialize(replacement);
                } catch (IOException ex) {
                    LOGGER.warn("Failed to serialize throwable {}", ClassUtils.getName(throwable), ex);
                    return null;
                }
            }
        }

        private static byte[] javaSerialize(Throwable throwable) throws IOException {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            try (ObjectOutputStream output = new ObjectOutputStream(buffer)) {
                output.writeObject(throwable);
            }
            return buffer.toByteArray();
        }

        private static Throwable deserializeThrowable(byte[] data) {
            try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(data))) {
                return (Throwable) input.readObject();
            } catch (IOException | ClassNotFoundException | ClassCastException e) {
                LOGGER.warn("Failed to deserialize throwable", e);
                return null;
            }
        }

        private static <E extends Enum<E>> E valueOf(Class<E> enumClass, String name, E defaultValue) {
            if (name == null) return defaultValue;
            try {
                return Enum.valueOf(enumClass, name);
            } catch (IllegalArgumentException e) {
                return defaultValue;
            }
        }
    }

    static {
        ignorePackages.add("java.");
        ignorePackages.add("jdk.");
        ignorePackages.add("sun.");
    }
}
