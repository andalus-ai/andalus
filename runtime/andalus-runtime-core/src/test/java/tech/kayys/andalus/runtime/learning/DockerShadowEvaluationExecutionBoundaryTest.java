package tech.kayys.andalus.runtime.learning;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DockerShadowEvaluationExecutionBoundaryTest {

    @Test
    void doesNotAdvertiseContainerIsolationWithoutExplicitDeploymentConfiguration() {
        DockerShadowEvaluationExecutionBoundary boundary = new DockerShadowEvaluationExecutionBoundary();
        assertEquals(ShadowEvaluationExecutionBoundary.IsolationLevel.NONE, boundary.isolationLevel());
    }

    @Test
    void malformedExecutablePathFailsReadinessInsteadOfThrowing() {
        DockerShadowEvaluationExecutionBoundary boundary = new DockerShadowEvaluationExecutionBoundary();
        boundary.dockerExecutable = "bad" + (char) 0 + "docker-path";
        boundary.workerImage = "registry.example/worker@sha256:" + "a".repeat(64);
        boundary.imageValidated = true;
        boundary.daemonValidated = true;

        assertEquals(ShadowEvaluationExecutionBoundary.IsolationLevel.NONE, boundary.isolationLevel());
    }

    @Test
    void relativeExecutablePathFailsClosed() {
        DockerShadowEvaluationExecutionBoundary boundary = new DockerShadowEvaluationExecutionBoundary();
        boundary.dockerExecutable = "docker";
        boundary.workerImage = "registry.example/worker@sha256:" + "a".repeat(64);
        boundary.imageValidated = true;
        boundary.daemonValidated = true;

        assertEquals(ShadowEvaluationExecutionBoundary.IsolationLevel.NONE, boundary.isolationLevel());
    }
}
