package tech.kayys.andalus.api.grpc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import io.grpc.MethodDescriptor;
import org.junit.jupiter.api.Test;

class GeneratedGrpcContractTest {

    @Test
    void preservesFileAndJavaPackageIdentity() {
        var descriptor = AndalusApiProto.getDescriptor();

        assertEquals("andalus.api", descriptor.getPackage());
        assertEquals("tech.kayys.andalus.api.grpc", descriptor.getOptions().getJavaPackage());
        assertEquals("AndalusApiProto", descriptor.getOptions().getJavaOuterClassname());
    }

    @Test
    void generatesTheExpectedServiceDescriptors() {
        assertService("ProjectService", ProjectServiceGrpc.getServiceDescriptor());
        assertService("CodeService", CodeServiceGrpc.getServiceDescriptor());
        assertService("AndalusService", AndalusServiceGrpc.getServiceDescriptor());
        assertService("SessionService", SessionServiceGrpc.getServiceDescriptor());
        assertService("SdkService", SdkServiceGrpc.getServiceDescriptor());
        assertService("KnowledgeService", KnowledgeServiceGrpc.getServiceDescriptor());
        assertService("KnowledgeGraphService", KnowledgeGraphServiceGrpc.getServiceDescriptor());
        assertService("MemoryVisualizationService", MemoryVisualizationServiceGrpc.getServiceDescriptor());
    }

    @Test
    void preservesRepresentativeRpcStreamingShapes() {
        assertEquals(MethodDescriptor.MethodType.SERVER_STREAMING,
                CodeServiceGrpc.getStreamCodeMethod().getType());
        assertEquals(MethodDescriptor.MethodType.UNARY,
                CodeServiceGrpc.getGenerateMethod().getType());
        assertEquals(MethodDescriptor.MethodType.SERVER_STREAMING,
                SessionServiceGrpc.getGetTranscriptMethod().getType());
        assertEquals(MethodDescriptor.MethodType.SERVER_STREAMING,
                SdkServiceGrpc.getSdkStreamMethod().getType());
    }

    @Test
    void preservesRepresentativeFieldNumbers() {
        var codeRequest = AndalusApiProto.getDescriptor().findMessageTypeByName("CodeRequest");
        var codeChunk = AndalusApiProto.getDescriptor().findMessageTypeByName("CodeChunk");

        assertNotNull(codeRequest);
        assertNotNull(codeChunk);
        assertEquals(3, codeRequest.findFieldByName("prompt").getNumber());
        assertEquals(6, codeRequest.findFieldByName("once").getNumber());
        assertEquals(6, codeChunk.findFieldByName("meta").getNumber());
    }

    private static void assertService(String expectedName, io.grpc.ServiceDescriptor descriptor) {
        assertEquals("andalus.api." + expectedName, descriptor.getName());
        assertNotNull(descriptor);
    }
}
