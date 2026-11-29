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

    private static FeedbackAdaptationGate.Result approved() {
        return new FeedbackAdaptationGate.Result("proposal-1", true, List.of(),
                "approval-1", "reviewer-1", "snapshot-1");
    }

    private static ShadowEvaluationExecutionBoundary.ExecutionRequest request() {
        return new ShadowEvaluationExecutionBoundary.ExecutionRequest(
                "run-1", proposal(), "approval-1", "baseline-model", "v1",
                descriptor("baseline-evaluator", "1"), artifact("baseline-model", "v1",
                        "baseline-evaluator", "1", "baseline-config"),
                "candidate-model", "v2", descriptor("candidate-evaluator", "2"),
                artifact("candidate-model", "v2", "candidate-evaluator", "2", "candidate-config"),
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
