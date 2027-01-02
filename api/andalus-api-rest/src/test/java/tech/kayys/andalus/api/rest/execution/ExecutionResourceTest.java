package tech.kayys.andalus.api.rest.execution;

import io.quarkus.security.identity.SecurityIdentity;
import jakarta.ws.rs.core.Response;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tech.kayys.andalus.agent.AgentContext;
import tech.kayys.andalus.agent.AgentResponse;
import tech.kayys.andalus.execution.AgentExecution;
import tech.kayys.andalus.execution.AgentExecutionService;
import tech.kayys.andalus.execution.ExecutionStatus;
import tech.kayys.andalus.execution.AgentExecutionState;
import tech.kayys.andalus.execution.ExecutionLifecycleRecord;
import tech.kayys.andalus.execution.ExecutionPhase;

import java.time.Instant;
import tech.kayys.andalus.execution.event.ExecutionEvent;
import tech.kayys.andalus.execution.event.ExecutionEventType;
import tech.kayys.andalus.execution.event.InMemoryEventLedger;

import java.lang.reflect.Proxy;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.*;

class ExecutionResourceTest {

    private ExecutionResource resource;
    private StubAgentExecutionService executionService;
    private InMemoryEventLedger eventLedger;

    @BeforeEach
    void setUp() {
        resource = new ExecutionResource();
        resource.securityIdentity = tenantIdentity("tenant-a");
        executionService = new StubAgentExecutionService();
        resource.agentExecutionService = executionService;
        eventLedger = new InMemoryEventLedger();
        resource.eventLedger = eventLedger;
    }

    @Test
    void stateEndpointReadsTheLiveTenantScopedExecution() {
        StubExecution execution = new StubExecution("exec-1", ExecutionStatus.RUNNING);
        executionService.register("tenant-a", execution);

        Response response = resource.getState("exec-1");

        assertEquals(Response.Status.OK.getStatusCode(), response.getStatus());
        assertEquals("RUNNING", ((Map<?, ?>) response.getEntity()).get("state"));
    }

    @Test
    void durableStateIsReturnedWhenExecutionIsNotLiveOnThisInstance() {
        AgentExecutionState state = new AgentExecutionState(
                "exec-1", ExecutionStatus.PAUSED, ExecutionPhase.CONTEXT,
                2, 7, "checkpoint-7", "event-7", "model-1",
                12, 34, Instant.parse("2027-01-02T10:00:00Z"),
                Instant.parse("2027-01-02T10:05:00Z"));
        executionService.durableState = Optional.of(
                new ExecutionLifecycleRecord("tenant-a", "exec-1", 8, state));

        Response response = resource.getState("exec-1");

        assertEquals(Response.Status.OK.getStatusCode(), response.getStatus());
        ExecutionResource.DurableStateResponse body =
                (ExecutionResource.DurableStateResponse) response.getEntity();
        assertEquals(ExecutionStatus.PAUSED, body.state());
        assertEquals(ExecutionPhase.CONTEXT, body.phase());
        assertEquals(8, body.version());
        assertEquals("DURABLE_PROJECTION", body.source());
    }

    @Test
    void durableStateLookupDoesNotCrossTenantBoundaries() {
        AgentExecutionState state = new AgentExecutionState(
                "exec-1", ExecutionStatus.PAUSED, ExecutionPhase.CONTEXT,
                1, 1, null, null, null, 0, 0, Instant.now(), Instant.now());
        executionService.durableState = Optional.of(
                new ExecutionLifecycleRecord("tenant-b", "exec-1", 1, state));

        Response response = resource.getState("exec-1");

        assertEquals(Response.Status.NOT_FOUND.getStatusCode(), response.getStatus());
    }

    @Test
    void executionLookupDoesNotCrossTenantBoundaries() {
        executionService.register("tenant-b", new StubExecution("exec-1", ExecutionStatus.RUNNING));

        Response response = resource.getState("exec-1");

        assertEquals(Response.Status.NOT_FOUND.getStatusCode(), response.getStatus());
        assertEquals("EXECUTION_NOT_FOUND", ((Map<?, ?>) response.getEntity()).get("code"));
    }

    @Test
    void transitionEndpointInvokesCooperativePauseOnTheLiveExecution() {
        StubExecution execution = new StubExecution("exec-1", ExecutionStatus.RUNNING);
        executionService.register("tenant-a", execution);

        Response response = resource.transition(
                "exec-1", new ExecutionResource.TransitionRequest("PAUSED", "operator request"));

        assertEquals(Response.Status.OK.getStatusCode(), response.getStatus());
        assertEquals(ExecutionStatus.PAUSED, execution.status());
        assertEquals("PAUSED", ((Map<?, ?>) response.getEntity()).get("state"));
    }

    @Test
    void transitionEndpointInvokesCancellationAndRejectsArbitraryTerminalStates() {
        StubExecution execution = new StubExecution("exec-1", ExecutionStatus.RUNNING);
        executionService.register("tenant-a", execution);

        Response rejected = resource.transition(
                "exec-1", new ExecutionResource.TransitionRequest("COMPLETED", "client request"));
        assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), rejected.getStatus());
        assertEquals(ExecutionStatus.RUNNING, execution.status());

        Response cancelled = resource.transition(
                "exec-1", new ExecutionResource.TransitionRequest("CANCELLED", "operator request"));
        assertEquals(Response.Status.OK.getStatusCode(), cancelled.getStatus());
        assertEquals(ExecutionStatus.CANCELLED, execution.status());
    }

    @Test
    void executionHistoryIsTenantScopedAndPaginatedInStableAppendOrder() {
        eventLedger.record("tenant-a", ExecutionEvent.of(
                "exec-1", 30, ExecutionEventType.EXECUTION_STARTED, "runtime", Map.of("step", 1)));
        eventLedger.record("tenant-a", ExecutionEvent.of(
                "exec-1", 10, ExecutionEventType.TOOL_EXECUTED, "tool", Map.of("step", 2)));
        eventLedger.record("tenant-a", ExecutionEvent.of(
                "exec-1", 20, ExecutionEventType.EXECUTION_COMPLETED, "runtime", Map.of("step", 3)));
        eventLedger.record("tenant-b", ExecutionEvent.of(
                "exec-1", 40, ExecutionEventType.EXECUTION_FAILED, "runtime", Map.of()));

        Response first = resource.getHistory("exec-1", null, 2);
        assertEquals(Response.Status.OK.getStatusCode(), first.getStatus());
        ExecutionResource.HistoryResponse firstPage =
                (ExecutionResource.HistoryResponse) first.getEntity();
        assertEquals(2, firstPage.events().size());
        assertEquals(ExecutionEventType.EXECUTION_STARTED, firstPage.events().getFirst().type());
        assertTrue(firstPage.hasMore());
        assertEquals("PROCESS_LOCAL", firstPage.durability());

        Response second = resource.getHistory("exec-1", firstPage.nextCursor(), 2);
        ExecutionResource.HistoryResponse secondPage =
                (ExecutionResource.HistoryResponse) second.getEntity();
        assertEquals(1, secondPage.events().size());
        assertEquals(ExecutionEventType.EXECUTION_COMPLETED, secondPage.events().getFirst().type());
        assertFalse(secondPage.hasMore());
    }

    @Test
    void executionHistoryRejectsInvalidCursorsAndUnboundedPageSizes() {
        Response invalidCursor = resource.getHistory("exec-1", "not-a-cursor", 10);
        assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), invalidCursor.getStatus());

        Response invalidLimit = resource.getHistory("exec-1", null, 201);
        assertEquals(Response.Status.BAD_REQUEST.getStatusCode(), invalidLimit.getStatus());
    }

    @Test
    void unsupportedLedgerHistoryFailsClosedWithStableErrorCode() {
        resource.eventLedger = new InMemoryEventLedger() {
            @Override
            public tech.kayys.andalus.execution.event.ExecutionEventPage page(
                    String tenantId, String executionId, String cursor, int limit) {
                throw new UnsupportedOperationException("history unavailable");
            }
        };

        Response response = resource.getHistory("exec-1", null, 10);
        assertEquals(Response.Status.SERVICE_UNAVAILABLE.getStatusCode(), response.getStatus());
        assertEquals("EXECUTION_HISTORY_UNAVAILABLE",
                ((Map<?, ?>) response.getEntity()).get("code"));
    }

    @Test
    void recoveryRemainsUnavailableUntilContinuationAuthorityIsConnected() {
        assertUnavailable(resource.assessRecovery("exec-1"), "EXECUTION_RECOVERY_UNAVAILABLE");
        assertUnavailable(resource.planRecovery("exec-1"), "EXECUTION_RECOVERY_UNAVAILABLE");
        assertUnavailable(resource.executeRecovery("exec-1"), "EXECUTION_RECOVERY_UNAVAILABLE");
    }

    @Test
    void missingTenantClaimIsRejectedBeforeExecutionLookup() {
        resource.securityIdentity = tenantIdentity(null);
        assertThrows(jakarta.ws.rs.ForbiddenException.class, () -> resource.getState("exec-1"));
    }

    private static void assertUnavailable(Response response, String code) {
        assertEquals(Response.Status.SERVICE_UNAVAILABLE.getStatusCode(), response.getStatus());
        assertEquals(code, ((Map<?, ?>) response.getEntity()).get("code"));
    }

    private static SecurityIdentity tenantIdentity(String tenantId) {
        return (SecurityIdentity) Proxy.newProxyInstance(
                SecurityIdentity.class.getClassLoader(),
                new Class<?>[]{SecurityIdentity.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "isAnonymous" -> false;
                    case "getAttribute" -> "tenantId".equals(args[0]) ? tenantId : null;
                    case "getPrincipal" -> (java.security.Principal) () -> "test-user";
                    default -> null;
                });
    }

    private static final class StubAgentExecutionService extends AgentExecutionService {
        private final Map<String, AgentExecution> executions = new ConcurrentHashMap<>();
        private Optional<ExecutionLifecycleRecord> durableState = Optional.empty();

        void register(String tenantId, AgentExecution execution) {
            executions.put(tenantId + ":" + execution.id(), execution);
        }

        @Override
        public Optional<AgentExecution> findExecution(String tenantId, String executionId) {
            return Optional.ofNullable(executions.get(tenantId + ":" + executionId));
        }

        @Override
        public Optional<ExecutionLifecycleRecord> findDurableState(String tenantId, String executionId) {
            return durableState.filter(record -> record.tenantId().equals(tenantId)
                    && record.executionId().equals(executionId));
        }
    }

    private static final class StubExecution implements AgentExecution {
        private final String id;
        private volatile ExecutionStatus status;

        private StubExecution(String id, ExecutionStatus status) {
            this.id = id;
            this.status = status;
        }

        @Override public String id() { return id; }
        @Override public AgentContext agentContext() { return null; }
        @Override public ExecutionStatus status() { return status; }
        @Override public CompletionStage<AgentResponse> execute() { return CompletableFuture.completedFuture(null); }
        @Override public AgentResponse executeSync() { return null; }
        @Override public AgentResponse join() { return null; }
        @Override public void pause() { status = ExecutionStatus.PAUSED; }
        @Override public void resume() { status = ExecutionStatus.RUNNING; }
        @Override public void cancel() { status = ExecutionStatus.CANCELLED; }
    }
}
