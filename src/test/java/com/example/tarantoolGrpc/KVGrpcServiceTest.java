package com.example.tarantoolGrpc;

import com.example.kv.*;
import com.google.protobuf.ByteString;
import com.google.protobuf.Empty;
import io.grpc.ManagedChannel;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.testing.GrpcCleanupRule;
import org.junit.Rule;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class KVGrpcServiceTest {
    @Rule
    public final GrpcCleanupRule grpcCleanup = new GrpcCleanupRule();

    @Mock
    private KVRepository repository;

    private KVServiceGrpc.KVServiceBlockingStub stub;
    private ManagedChannel channel;

    @BeforeEach
    void setUp() throws Exception {
        String serverName = InProcessServerBuilder.generateName();

        InProcessServerBuilder.forName(serverName)
                .addService(new KVGrpcService(repository))
                .directExecutor()
                .build()
                .start();

        channel = InProcessChannelBuilder.forName(serverName)
                .directExecutor()
                .build();

        stub = KVServiceGrpc.newBlockingStub(channel);
    }

    @AfterEach
    void tearDown() {
        channel.shutdownNow();
    }

    // ─── PUT ────────────────────────────────────────────────────────────────

    @Test
    void put_withValue_savesAndReturns() {
        byte[] value = "hello".getBytes();
        doReturn(Arrays.asList("key1", value))
                .when(repository).put("key1", value);

        KVResponse response = stub.put(
                KVPair.newBuilder()
                        .setKey("key1")
                        .setValue(ByteString.copyFrom(value))
                        .build()
        );

        assertEquals("key1", response.getKv().getKey());
        assertArrayEquals(value, response.getKv().getValue().toByteArray());
        verify(repository).put("key1", value);
    }

    @Test
    void put_withNullValue_savesNullAndReturnsAbsentValue() {
        doReturn(Arrays.asList("key-null", null))
                .when(repository).put("key-null", null);

        KVResponse response = stub.put(
                KVPair.newBuilder()
                        .setKey("key-null")
                        .build()
        );

        assertEquals("key-null", response.getKv().getKey());
        assertFalse(response.getKv().hasValue(), "value должен быть absent (null)");
        verify(repository).put("key-null", null);
    }

    @Test
    void put_repositoryThrows_returnsInternalError() {
        doThrow(new RuntimeException("DB error"))
                .when(repository).put(anyString(), any());

        StatusRuntimeException ex = assertThrows(StatusRuntimeException.class, () ->
                stub.put(KVPair.newBuilder().setKey("k").build())
        );

        assertEquals(Status.Code.INTERNAL, ex.getStatus().getCode());
    }

    // ─── GET ────────────────────────────────────────────────────────────────

    @Test
    void get_existingKey_returnsValue() {
        byte[] value = "world".getBytes();
        doReturn(Arrays.asList("key1", value))
                .when(repository).get("key1");

        KVResponse response = stub.get(
                KeyRequest.newBuilder().setKey("key1").build()
        );

        assertEquals("key1", response.getKv().getKey());
        assertArrayEquals(value, response.getKv().getValue().toByteArray());
    }

    @Test
    void get_existingKeyWithNullValue_returnsAbsentValue() {
        doReturn(Arrays.asList("key-null", null))
                .when(repository).get("key-null");

        KVResponse response = stub.get(
                KeyRequest.newBuilder().setKey("key-null").build()
        );

        assertEquals("key-null", response.getKv().getKey());
        assertFalse(response.getKv().hasValue(), "value должен быть absent для null");
    }

    @Test
    void get_missingKey_returnsNotFound() {
        doReturn(null).when(repository).get("missing");

        StatusRuntimeException ex = assertThrows(StatusRuntimeException.class, () ->
                stub.get(KeyRequest.newBuilder().setKey("missing").build())
        );

        assertEquals(Status.Code.NOT_FOUND, ex.getStatus().getCode());
        assertTrue(ex.getStatus().getDescription().contains("missing"));
    }

    @Test
    void get_repositoryThrows_returnsInternalError() {
        doThrow(new RuntimeException("timeout"))
                .when(repository).get(anyString());

        StatusRuntimeException ex = assertThrows(StatusRuntimeException.class, () ->
                stub.get(KeyRequest.newBuilder().setKey("k").build())
        );

        assertEquals(Status.Code.INTERNAL, ex.getStatus().getCode());
    }

    // ─── DELETE ─────────────────────────────────────────────────────────────

    @Test
    void delete_existingKey_returnsDeletedRecord() {
        byte[] value = "v".getBytes();
        doReturn(Arrays.asList("key1", value))
                .when(repository).delete("key1");

        KVResponse response = stub.delete(
                KeyRequest.newBuilder().setKey("key1").build()
        );

        assertEquals("key1", response.getKv().getKey());
        verify(repository).delete("key1");
    }

    @Test
    void delete_missingKey_returnsNotFound() {
        doReturn(null).when(repository).delete("ghost");

        StatusRuntimeException ex = assertThrows(StatusRuntimeException.class, () ->
                stub.delete(KeyRequest.newBuilder().setKey("ghost").build())
        );

        assertEquals(Status.Code.NOT_FOUND, ex.getStatus().getCode());
    }

    // ─── RANGE ──────────────────────────────────────────────────────────────

    @Test
    void range_returnsStreamOfPairs() {
        doAnswer(invocation -> {
            Consumer<List<?>> consumer = invocation.getArgument(2);
            consumer.accept(Arrays.asList("b", "val-b".getBytes()));
            consumer.accept(Arrays.asList("c", "val-c".getBytes()));
            return null;
        }).when(repository).range(eq("b"), eq("d"), any());

        List<KVResponse> responses = new java.util.ArrayList<>();
        stub.range(RangeRequest.newBuilder()
                .setKeySince("b")
                .setKeyTo("d")
                .build()
        ).forEachRemaining(responses::add);

        assertEquals(2, responses.size());
        assertEquals("b", responses.get(0).getKv().getKey());
        assertEquals("c", responses.get(1).getKv().getKey());
        assertArrayEquals("val-b".getBytes(),
                responses.get(0).getKv().getValue().toByteArray());
    }

    @Test
    void range_emptyResult_returnsEmptyStream() {
        doAnswer(invocation -> null)
                .when(repository).range(anyString(), anyString(), any());

        List<KVResponse> responses = new java.util.ArrayList<>();
        stub.range(RangeRequest.newBuilder()
                .setKeySince("x")
                .setKeyTo("z")
                .build()
        ).forEachRemaining(responses::add);

        assertTrue(responses.isEmpty());
    }

    @Test
    void range_repositoryThrows_returnsInternalError() {
        doThrow(new RuntimeException("oops"))
                .when(repository).range(anyString(), anyString(), any());

        StatusRuntimeException ex = assertThrows(StatusRuntimeException.class, () ->
                stub.range(RangeRequest.newBuilder()
                        .setKeySince("a")
                        .setKeyTo("z")
                        .build()
                ).forEachRemaining(r -> {})
        );

        assertEquals(Status.Code.INTERNAL, ex.getStatus().getCode());
    }

    // ─── COUNT ──────────────────────────────────────────────────────────────

    @Test
    void count_returnsNumberOfRecords() {
        when(repository.count()).thenReturn(42L);

        CountResponse response = stub.count(Empty.getDefaultInstance());

        assertEquals(42L, response.getCount());
    }

    @Test
    void count_emptySpace_returnsZero() {
        when(repository.count()).thenReturn(0L);

        CountResponse response = stub.count(Empty.getDefaultInstance());

        assertEquals(0L, response.getCount());
    }
}