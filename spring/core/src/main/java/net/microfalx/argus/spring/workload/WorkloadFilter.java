package net.microfalx.argus.spring.workload;

import jakarta.servlet.*;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;

/**
 * Counts the requests served by the web container.
 * <p>
 * A request is <i>active</i> while a thread processes it and <i>waiting</i> while it is asynchronous and its thread
 * was released. A request blocked in its own thread (I/O, locks) is active, since it still uses a thread. Only server
 * errors (5xx) and exceptions which reach the container are failures; a client error (4xx) or a client which
 * disconnects while it receives the response is a completed request.
 * <p>
 * The filter must be mapped to {@link DispatcherType#REQUEST} and {@link DispatcherType#ASYNC}.
 */
class WorkloadFilter implements Filter {

    private static final String ATTRIBUTE = WorkloadFilter.class.getName();

    private final AtomicInteger active = new AtomicInteger();
    private final AtomicInteger waiting = new AtomicInteger();
    private final LongAdder completed = new LongAdder();
    private final LongAdder failed = new LongAdder();

    int getActive() {
        return active.get();
    }

    int getWaiting() {
        return waiting.get();
    }

    long getCompleted() {
        return completed.sum();
    }

    long getFailed() {
        return failed.sum();
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain) throws IOException, ServletException {
        Tracker tracker = (Tracker) request.getAttribute(ATTRIBUTE);
        if (tracker == null) {
            tracker = new Tracker(response);
            request.setAttribute(ATTRIBUTE, tracker);
        }
        tracker.stopWaiting();
        active.incrementAndGet();
        try {
            chain.doFilter(request, response);
        } catch (Throwable e) {
            tracker.fail(e);
            throw e;
        } finally {
            active.decrementAndGet();
            if (request.isAsyncStarted()) {
                tracker.startWaiting(request);
            } else {
                tracker.finish();
            }
        }
    }

    /**
     * Tracks one request, across all its dispatches.
     */
    private class Tracker implements AsyncListener {

        private final ServletResponse response;
        private final AtomicBoolean suspended = new AtomicBoolean();
        private final AtomicBoolean finished = new AtomicBoolean();
        private volatile boolean failure;

        private Tracker(ServletResponse response) {
            this.response = response;
        }

        private void startWaiting(ServletRequest request) {
            if (suspended.compareAndSet(false, true)) waiting.incrementAndGet();
            try {
                request.getAsyncContext().addListener(this);
            } catch (IllegalStateException e) {
                // completed in the meantime by another thread
                finish();
            }
        }

        private void stopWaiting() {
            if (suspended.compareAndSet(true, false)) waiting.decrementAndGet();
        }

        private void fail(Throwable throwable) {
            // once the response is on its way, an I/O failure means that the client is gone
            if (throwable instanceof IOException && response.isCommitted()) return;
            failure = true;
        }

        private void finish() {
            stopWaiting();
            if (!finished.compareAndSet(false, true)) return;
            boolean serverError = response instanceof HttpServletResponse httpResponse && httpResponse.getStatus() >= 500;
            if (failure || serverError) {
                failed.increment();
            } else {
                completed.increment();
            }
        }

        @Override
        public void onComplete(AsyncEvent event) {
            finish();
        }

        @Override
        public void onTimeout(AsyncEvent event) {
            // the application can still provide a response, the outcome is known on completion
        }

        @Override
        public void onError(AsyncEvent event) {
            fail(event.getThrowable());
        }

        @Override
        public void onStartAsync(AsyncEvent event) {
            // the filter adds the listener again when the dispatch ends
        }
    }
}
