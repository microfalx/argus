package net.microfalx.argus.api;

/**
 * An interface to intercept issues and alerts.
 */
public interface IssueListener {

    /**
     * Invoked when an issue is reported.
     *
     * @param issue the issue
     */
    default void onIssue(Issue issue) {
        // do nothing by default
    }

    /**
     * Invoked when an alert is reported.
     *
     * @param alert the alert
     */
    default void onAlert(Alert alert) {
        // do nothing by default
    }
}
