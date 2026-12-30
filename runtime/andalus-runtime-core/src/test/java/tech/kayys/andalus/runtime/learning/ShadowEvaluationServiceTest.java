package tech.kayys.andalus.runtime.learning;

import org.junit.jupiter.api.Test;
import tech.kayys.andalus.harness.evaluation.Evaluator;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.*;

class ShadowEvaluationServiceTest {

    @Test
    void rejectsExecutionWhenExactProposalApprovalIsNotGranted() {
        ShadowEvaluationService service = new ShadowEvaluationService();
        FeedbackTrendReviewService reviews = mock(FeedbackTrendReviewService.class);
        service.reviewService = reviews;
        var request = request();
        when(reviews.evaluateForShadow(request.proposal(), "reviewer-1"))
                .thenReturn(new FeedbackAdaptationGate.Result("proposal-1", false,
                        List.of(FeedbackAdaptationGate.BlockReason.APPROVAL_NOT_FOUND),
                        null, null, "snapshot-1"));

        assertThatThrownBy(() -> service.evaluateAndRecord(request, "reviewer-1"))
                .isInstanceOf(SecurityException.class)
                .hasMessageContaining("not authorized");
        verify(reviews).evaluateForShadow(request.proposal(), "reviewer-1");
    }

    @Test
    void rejectsBlankAuthenticatedReviewerBeforeConsultingApprovalStore() {
        ShadowEvaluationService service = new ShadowEvaluationService();
        FeedbackTrendReviewService reviews = mock(FeedbackTrendReviewService.class);
        service.reviewService = reviews;

        assertThatThrownBy(() -> service.evaluateAndRecord(request(), " "))
                .isInstanceOf(SecurityException.class)
                .hasMessageContaining("reviewer identity");
        verifyNoInteractions(reviews);
    }

    @Test
    void legacyHostLoadedEvaluatorEntryPointAlwaysFailsClosed() {
        ShadowEvaluationService service = new ShadowEvaluationService();
        ShadowEvaluationRunner.RunRequest legacy = new ShadowEvaluationRunner.RunRequest(
                "run-1", proposal(), "approval-1",
                "baseline-model", "v1", item -> java.util.concurrent.CompletableFuture.completedFuture(
                        new Evaluator.CaseResult(item.id(), Map.of("quality", 0.8), true, null)),
                descriptor("baseline-evaluator", "1"),
                "candidate-model", "v2", item -> java.util.concurrent.CompletableFuture.completedFuture(
                        new Evaluator.CaseResult(item.id(), Map.of("quality", 0.9), true, null)),
                descriptor("candidate-evaluator", "2"),
                dataset(), List.of(new ShadowEvaluationRunner.MetricRule(
                        "quality", ShadowEvaluationReport.Direction.HIGHER_IS_BETTER, 0.01)));

        assertThatThrownBy(() -> service.evaluateAndRecord(legacy, "reviewer-1"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("host-process");
    }

    @Test
    void rejectsWorkerReportWithMismatchedDatasetFingerprint() {
        var request = request();
        ShadowEvaluationReport valid = report(request, ShadowEvaluationRunner.fingerprint(dataset()));
        ShadowEvaluationReport tampered = report(request, "wrong-dataset-fingerprint");

        assertThatCode(() -> ShadowEvaluationService.validateReportBinding(request, valid)).doesNotThrowAnyException();
        assertThatThrownBy(() -> ShadowEvaluationService.validateReportBinding(request, tampered))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("does not match");
    }

    @Test
    void rejectsMissingIsolatedBoundaryBeforeWorkerExecution() {
        ShadowEvaluationService service = new ShadowEvaluationService();
        FeedbackTrendReviewService reviews = mock(FeedbackTrendReviewService.class);
        service.reviewService = reviews;
        var request = request();
        when(reviews.evaluateForShadow(request.proposal(), "reviewer-1"))
                .thenReturn(approved());

        jakarta.enterprise.inject.Instance<javax.sql.DataSource> dataSources = mock(jakarta.enterprise.inject.Instance.class);
        when(dataSources.isResolvable()).thenReturn(true);
        when(dataSources.isAmbiguous()).thenReturn(false);
        when(dataSources.get()).thenReturn(mock(javax.sql.DataSource.class));
        service.dataSources = dataSources;

        jakarta.enterprise.inject.Instance<ShadowEvaluationExecutionBoundary> boundaries =
                mock(jakarta.enterprise.inject.Instance.class);
        when(boundaries.isResolvable()).thenReturn(false);
        service.executionBoundaries = boundaries;

        assertThatThrownBy(() -> service.evaluateAndRecord(request, "reviewer-1"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("isolated shadow execution boundary");
        verify(boundaries, never()).get();
    }

    @Test
    void rejectsNonIsolatedBoundaryWithoutCallingWorker() {
        ShadowEvaluationService service = new ShadowEvaluationService();
        FeedbackTrendReviewService reviews = mock(FeedbackTrendReviewService.class);
        service.reviewService = reviews;
        var request = request();
        when(reviews.evaluateForShadow(request.proposal(), "reviewer-1"))
                .thenReturn(approved());

        jakarta.enterprise.inject.Instance<javax.sql.DataSource> dataSources = mock(jakarta.enterprise.inject.Instance.class);
        when(dataSources.isResolvable()).thenReturn(true);
        when(dataSources.isAmbiguous()).thenReturn(false);
        when(dataSources.get()).thenReturn(mock(javax.sql.DataSource.class));
        service.dataSources = dataSources;

        ShadowEvaluationExecutionBoundary boundary = mock(ShadowEvaluationExecutionBoundary.class);
        when(boundary.isolationLevel()).thenReturn(ShadowEvaluationExecutionBoundary.IsolationLevel.PROCESS_ONLY);
        jakarta.enterprise.inject.Instance<ShadowEvaluationExecutionBoundary> boundaries =
                mock(jakarta.enterprise.inject.Instance.class);
        when(boundaries.isResolvable()).thenReturn(true);
        when(boundaries.isAmbiguous()).thenReturn(false);
        when(boundaries.get()).thenReturn(boundary);
        service.executionBoundaries = boundaries;

        assertThatThrownBy(() -> service.evaluateAndRecord(request, "reviewer-1"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("OS-enforced isolation");
        verify(boundary, never()).execute(any());
    }

    @Test
    void recordsValidContainerWorkerReportInDurableHistory() throws Exception {
        ShadowEvaluationService service = new ShadowEvaluationService();
        FeedbackTrendReviewService reviews = mock(FeedbackTrendReviewService.class);
        service.reviewService = reviews;
        var request = request();
        when(reviews.evaluateForShadow(request.proposal(), "reviewer-1"))
                .thenReturn(approved(), approved());

        org.h2.jdbcx.JdbcDataSource jdbc = new org.h2.jdbcx.JdbcDataSource();
        jdbc.setURL("jdbc:h2:mem:shadow-service-" + java.util.UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        createShadowSchema(jdbc);

        jakarta.enterprise.inject.Instance<javax.sql.DataSource> dataSources =
                mock(jakarta.enterprise.inject.Instance.class);
        when(dataSources.isResolvable()).thenReturn(true);
        when(dataSources.isAmbiguous()).thenReturn(false);
        when(dataSources.get()).thenReturn(jdbc);
        service.dataSources = dataSources;

        ShadowEvaluationExecutionBoundary boundary = mock(ShadowEvaluationExecutionBoundary.class);
        when(boundary.isolationLevel()).thenReturn(ShadowEvaluationExecutionBoundary.IsolationLevel.CONTAINER);
        when(boundary.execute(request)).thenReturn(java.util.concurrent.CompletableFuture.completedFuture(
                report(request, ShadowEvaluationRunner.fingerprint(dataset()))));
        jakarta.enterprise.inject.Instance<ShadowEvaluationExecutionBoundary> boundaries =
                mock(jakarta.enterprise.inject.Instance.class);
        when(boundaries.isResolvable()).thenReturn(true);
        when(boundaries.isAmbiguous()).thenReturn(false);
        when(boundaries.get()).thenReturn(boundary);
        service.executionBoundaries = boundaries;

        ShadowEvaluationReport recorded = service.evaluateAndRecord(request, "reviewer-1")
                .toCompletableFuture().join();

        org.assertj.core.api.Assertions.assertThat(recorded.runId()).isEqualTo(request.runId());
        org.assertj.core.api.Assertions.assertThat(service.history(request.proposal()))
                .containsExactly(recorded);
        verify(boundary).execute(request);
        verify(reviews, times(2)).evaluateForShadow(request.proposal(), "reviewer-1");
    }


    @Test
    void malformedWorkerReportNeverCreatesDurableEvidence() throws Exception {
        var request = request();
        FeedbackTrendReviewService reviews = mock(FeedbackTrendReviewService.class);
        when(reviews.evaluateForShadow(request.proposal(), "reviewer-1")).thenReturn(approved());
        org.h2.jdbcx.JdbcDataSource jdbc = new org.h2.jdbcx.JdbcDataSource();
        jdbc.setURL("jdbc:h2:mem:shadow-malformed-" + java.util.UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        createShadowSchema(jdbc);
        ShadowEvaluationReport malformed = report(request, "wrong-dataset-fingerprint");
        ShadowEvaluationExecutionBoundary boundary = containerBoundary(request, malformed);
        ShadowEvaluationService service = configuredService(jdbc, reviews, boundary);

        assertThatThrownBy(() -> service.evaluateAndRecord(request, "reviewer-1")
                .toCompletableFuture().join())
                .isInstanceOf(java.util.concurrent.CompletionException.class)
                .hasRootCauseInstanceOf(IllegalStateException.class)
                .hasRootCauseMessage("isolated worker report does not match the authorized execution request");
        assertNoShadowRows(jdbc);
        verify(reviews, times(1)).evaluateForShadow(request.proposal(), "reviewer-1");
    }

    @Test
    void revokedApprovalAfterWorkerExecutionNeverCreatesDurableEvidence() throws Exception {
        var request = request();
        FeedbackTrendReviewService reviews = mock(FeedbackTrendReviewService.class);
        when(reviews.evaluateForShadow(request.proposal(), "reviewer-1"))
                .thenReturn(approved(), new FeedbackAdaptationGate.Result("proposal-1", false,
                        List.of(FeedbackAdaptationGate.BlockReason.APPROVAL_NOT_FOUND),
                        null, null, "snapshot-1"));
        org.h2.jdbcx.JdbcDataSource jdbc = new org.h2.jdbcx.JdbcDataSource();
        jdbc.setURL("jdbc:h2:mem:shadow-revoked-" + java.util.UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        createShadowSchema(jdbc);
        ShadowEvaluationExecutionBoundary boundary = containerBoundary(
                request, report(request, ShadowEvaluationRunner.fingerprint(dataset())));
        ShadowEvaluationService service = configuredService(jdbc, reviews, boundary);

        assertThatThrownBy(() -> service.evaluateAndRecord(request, "reviewer-1")
                .toCompletableFuture().join())
                .isInstanceOf(java.util.concurrent.CompletionException.class)
                .hasRootCauseInstanceOf(IllegalStateException.class)
                .hasRootCauseMessage("shadow evaluation is not authorized by the current proposal approval");
        assertNoShadowRows(jdbc);
        verify(boundary).execute(request);
        verify(reviews, times(2)).evaluateForShadow(request.proposal(), "reviewer-1");
    }

    @Test
    void metricInsertFailureRollsBackHeaderAndAllChildEvidence() throws Exception {
        var request = request();
        FeedbackTrendReviewService reviews = mock(FeedbackTrendReviewService.class);
        when(reviews.evaluateForShadow(request.proposal(), "reviewer-1")).thenReturn(approved(), approved());
        org.h2.jdbcx.JdbcDataSource jdbc = new org.h2.jdbcx.JdbcDataSource();
        jdbc.setURL("jdbc:h2:mem:shadow-rollback-" + java.util.UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        createShadowSchema(jdbc);
        try (java.sql.Connection connection = jdbc.getConnection();
             java.sql.Statement statement = connection.createStatement()) {
            statement.execute("ALTER TABLE andalus_feedback_shadow_evaluation_metric "
                    + "ADD CONSTRAINT reject_quality CHECK (metric_name <> 'quality')");
        }
        ShadowEvaluationExecutionBoundary boundary = containerBoundary(
                request, report(request, ShadowEvaluationRunner.fingerprint(dataset())));
        ShadowEvaluationService service = configuredService(jdbc, reviews, boundary);

        java.util.concurrent.CompletionException failure = org.junit.jupiter.api.Assertions.assertThrows(
                java.util.concurrent.CompletionException.class,
                () -> service.evaluateAndRecord(request, "reviewer-1").toCompletableFuture().join());
        org.junit.jupiter.api.Assertions.assertInstanceOf(IllegalStateException.class, failure.getCause());
        org.junit.jupiter.api.Assertions.assertEquals(
                "Unable to append shadow evaluation evidence", failure.getCause().getMessage());
        assertNoShadowRows(jdbc);
    }

    private static ShadowEvaluationService configuredService(
            javax.sql.DataSource jdbc, FeedbackTrendReviewService reviews,
            ShadowEvaluationExecutionBoundary boundary) {
        ShadowEvaluationService service = new ShadowEvaluationService();
        service.reviewService = reviews;
        jakarta.enterprise.inject.Instance<javax.sql.DataSource> dataSources =
                mock(jakarta.enterprise.inject.Instance.class);
        when(dataSources.isResolvable()).thenReturn(true);
        when(dataSources.isAmbiguous()).thenReturn(false);
        when(dataSources.get()).thenReturn(jdbc);
        service.dataSources = dataSources;
        jakarta.enterprise.inject.Instance<ShadowEvaluationExecutionBoundary> boundaries =
                mock(jakarta.enterprise.inject.Instance.class);
        when(boundaries.isResolvable()).thenReturn(true);
        when(boundaries.isAmbiguous()).thenReturn(false);
        when(boundaries.get()).thenReturn(boundary);
        service.executionBoundaries = boundaries;
        return service;
    }

    private static ShadowEvaluationExecutionBoundary containerBoundary(
            ShadowEvaluationExecutionBoundary.ExecutionRequest request, ShadowEvaluationReport result) {
        ShadowEvaluationExecutionBoundary boundary = mock(ShadowEvaluationExecutionBoundary.class);
        when(boundary.isolationLevel()).thenReturn(ShadowEvaluationExecutionBoundary.IsolationLevel.CONTAINER);
        when(boundary.execute(request)).thenReturn(java.util.concurrent.CompletableFuture.completedFuture(result));
        return boundary;
    }

    private static void assertNoShadowRows(javax.sql.DataSource jdbc) throws Exception {
        try (java.sql.Connection connection = jdbc.getConnection();
             java.sql.Statement statement = connection.createStatement()) {
            for (String table : List.of("andalus_feedback_shadow_evaluation",
                    "andalus_feedback_shadow_evaluation_metric",
                    "andalus_feedback_shadow_evaluation_evidence")) {
                try (java.sql.ResultSet rows = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
                    rows.next();
                    org.assertj.core.api.Assertions.assertThat(rows.getInt(1))
                            .as("no partial rows in " + table).isZero();
                }
            }
        }
    }

    private static void createShadowSchema(javax.sql.DataSource dataSource) throws Exception {
        try (java.sql.Connection connection = dataSource.getConnection();
             java.sql.Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE andalus_feedback_aggregation_snapshot (snapshot_id VARCHAR(36) PRIMARY KEY)");
            statement.execute("""
                    CREATE TABLE andalus_feedback_trend_review (
                        review_id VARCHAR(36) PRIMARY KEY,
                        disposition VARCHAR(32) NOT NULL,
                        assessment_decision VARCHAR(32) NOT NULL
                    )
                    """);
            statement.execute("""
                    CREATE TABLE andalus_feedback_adaptation_approval (
                        approval_id VARCHAR(36) PRIMARY KEY,
                        proposal_id VARCHAR(255) NOT NULL,
                        subject_kind VARCHAR(32) NOT NULL,
                        subject_id VARCHAR(255) NOT NULL,
                        source_snapshot_id VARCHAR(36) NOT NULL,
                        review_id VARCHAR(36) NOT NULL,
                        policy_fingerprint VARCHAR(128) NOT NULL,
                        reviewer_id VARCHAR(255) NOT NULL,
                        decision VARCHAR(16) NOT NULL,
                        rationale VARCHAR(4000) NOT NULL,
                        decided_at_epoch_millis BIGINT NOT NULL
                    )
                    """);
            statement.execute("""
                    CREATE TABLE andalus_feedback_shadow_evaluation (
                        run_id VARCHAR(36) PRIMARY KEY,
                        proposal_id VARCHAR(255) NOT NULL,
                        subject_kind VARCHAR(32) NOT NULL,
                        subject_id VARCHAR(255) NOT NULL,
                        source_snapshot_id VARCHAR(36) NOT NULL,
                        approval_id VARCHAR(36) NOT NULL,
                        policy_fingerprint VARCHAR(128) NOT NULL,
                        baseline_evaluator_id VARCHAR(255) NOT NULL,
                        baseline_evaluator_version VARCHAR(128) NOT NULL,
                        baseline_evaluator_config_fingerprint VARCHAR(128) NOT NULL,
                        candidate_evaluator_id VARCHAR(255) NOT NULL,
                        candidate_evaluator_version VARCHAR(128) NOT NULL,
                        candidate_evaluator_config_fingerprint VARCHAR(128) NOT NULL,
                        baseline_candidate_id VARCHAR(255) NOT NULL,
                        baseline_candidate_version VARCHAR(128) NOT NULL,
                        candidate_id VARCHAR(255) NOT NULL,
                        candidate_version VARCHAR(128) NOT NULL,
                        dataset_id VARCHAR(255) NOT NULL,
                        dataset_version VARCHAR(128) NOT NULL,
                        dataset_fingerprint VARCHAR(128) NOT NULL,
                        evaluation_status VARCHAR(16) NOT NULL,
                        evaluated_at_epoch_millis BIGINT NOT NULL
                    )
                    """);
            statement.execute("""
                    CREATE TABLE andalus_feedback_shadow_evaluation_metric (
                        run_id VARCHAR(36) NOT NULL, metric_order INTEGER NOT NULL,
                        metric_name VARCHAR(128) NOT NULL, baseline_value DOUBLE PRECISION NOT NULL,
                        candidate_value DOUBLE PRECISION NOT NULL, direction VARCHAR(32) NOT NULL,
                        required_improvement DOUBLE PRECISION NOT NULL,
                        PRIMARY KEY (run_id, metric_order)
                    )
                    """);
            statement.execute("""
                    CREATE TABLE andalus_feedback_shadow_evaluation_evidence (
                        run_id VARCHAR(36) NOT NULL, evidence_order INTEGER NOT NULL,
                        evidence_reference VARCHAR(2048) NOT NULL,
                        PRIMARY KEY (run_id, evidence_order)
                    )
                    """);
            statement.execute("INSERT INTO andalus_feedback_aggregation_snapshot(snapshot_id) VALUES ('snapshot-1')");
            statement.execute("""
                    INSERT INTO andalus_feedback_trend_review(review_id, disposition, assessment_decision)
                    VALUES ('review-1', 'ACCEPTED', 'SUPPORTED')
                    """);
            statement.execute("""
                    INSERT INTO andalus_feedback_adaptation_approval
                    (approval_id, proposal_id, subject_kind, subject_id, source_snapshot_id, review_id,
                     policy_fingerprint, reviewer_id, decision, rationale, decided_at_epoch_millis)
                    VALUES ('approval-1', 'proposal-1', 'TASK', 'task-1', 'snapshot-1', 'review-1',
                            'policy-fingerprint', 'reviewer-1', 'APPROVED', 'test approval', 1795910400000)
                    """);
        }
    }

    private static FeedbackAdaptationGate.Result approved() {
        return new FeedbackAdaptationGate.Result("proposal-1", true, List.of(),
                "approval-1", "reviewer-1", "snapshot-1");
    }

    private static ShadowEvaluationExecutionBoundary.ExecutionRequest request() {
        return new ShadowEvaluationExecutionBoundary.ExecutionRequest(
                "run-1", proposal(), "approval-1", "baseline-model", "v1",
                descriptor("baseline-evaluator", "1"), artifact("baseline-model", "v1",
                        "baseline-evaluator", "1", descriptor("baseline-evaluator", "1").configurationFingerprint()),
                "candidate-model", "v2", descriptor("candidate-evaluator", "2"),
                artifact("candidate-model", "v2", "candidate-evaluator", "2",
                        descriptor("candidate-evaluator", "2").configurationFingerprint()),
                dataset(), List.of(new ShadowEvaluationRunner.MetricRule(
                        "quality", ShadowEvaluationReport.Direction.HIGHER_IS_BETTER, 0.01)));
    }

    private static ShadowEvaluationReport report(
            ShadowEvaluationExecutionBoundary.ExecutionRequest request, String fingerprint) {
        return new ShadowEvaluationReport(request.runId(), request.proposal().id(), request.proposal().subject(),
                request.proposal().sourceSnapshotId(), request.approvalId(),
                request.proposal().policyFingerprint(),
                request.baselineDescriptor().id(), request.baselineDescriptor().version(),
                request.baselineDescriptor().configurationFingerprint(),
                request.candidateDescriptor().id(), request.candidateDescriptor().version(),
                request.candidateDescriptor().configurationFingerprint(),
                request.baselineCandidateId(), request.baselineCandidateVersion(),
                request.candidateId(), request.candidateVersion(),
                request.dataset().id(), request.dataset().version(), fingerprint,
                ShadowEvaluationReport.Status.PASS,
                List.of(new ShadowEvaluationReport.Metric("quality", 0.8, 0.9,
                        ShadowEvaluationReport.Direction.HIGHER_IS_BETTER, 0.01)),
                List.of("baseline:evidence", "candidate:evidence"), Instant.parse("2026-11-29T00:00:00Z"));
    }

    private static ShadowEvaluationManifest.EvaluatorArtifactManifest artifact(
            String candidate, String candidateVersion, String evaluator, String evaluatorVersion, String config) {
        return new ShadowEvaluationManifest.EvaluatorArtifactManifest(
                evaluator + "-artifact", "1", "artifact://" + evaluator,
                "a".repeat(64), candidate, candidateVersion, evaluator, evaluatorVersion,
                config, "signer-1", "signature-1");
    }

    private static Evaluator.EvaluatorDescriptor descriptor(String id, String version) {
        return new Evaluator.EvaluatorDescriptor(id, version, Map.of("config", id.equals("baseline-evaluator")
                ? "baseline-config" : "candidate-config"));
    }

    private static Evaluator.Dataset dataset() {
        return new Evaluator.Dataset("validation", "v1",
                List.of(new Evaluator.EvaluationCase("case-1", "input", "expected", Map.of())));
    }

    private static FeedbackAdaptationGate.Proposal proposal() {
        return new FeedbackAdaptationGate.Proposal("proposal-1",
                new FeedbackAggregationRecoveryService.Subject(
                        FeedbackAggregationRecoveryService.SubjectKind.TASK, "task-1"),
                "snapshot-1", "policy-fingerprint");
    }

}
