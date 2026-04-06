package com.example.tarantoolGrpc;

import com.example.kv.*;
import com.google.protobuf.ByteString;
import com.google.protobuf.Empty;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import net.devh.boot.grpc.server.service.GrpcService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

@GrpcService
public class KVGrpcService extends KVServiceGrpc.KVServiceImplBase {

    private static final Logger log = LoggerFactory.getLogger(KVGrpcService.class);

    private final KVRepository repository;

    public KVGrpcService(KVRepository repository) {
        this.repository = repository;
    }

    /**
     * Сохраняет или перезаписывает запись по ключу
     * Если поле value не задано, сохраняет null
     * Возвращает сохранённую запись
     */
    @Override
    public void put(KVPair request, StreamObserver<KVResponse> responseObserver) {
        String key = request.getKey();
        log.debug("put: key={}, hasValue={}", key, request.hasValue());
        try {
            byte[] value = request.hasValue() ? request.getValue().toByteArray() : null;
            List<?> stored = repository.put(key, value);
            log.debug("put: success, key={}", key);
            responseObserver.onNext(buildResponse(stored));
            responseObserver.onCompleted();
        } catch (Exception e) {
            log.error("put: failed for key={}", key, e);
            responseObserver.onError(
                    Status.INTERNAL.withDescription(e.getMessage()).withCause(e).asRuntimeException()
            );
        }
    }

    /**
     * Возвращает запись по ключу
     * Если ключ не найден - возвращает статус NOT_FOUND
     * Если value был сохранён как null - поле value в ответе absent
     */
    @Override
    public void get(KeyRequest request, StreamObserver<KVResponse> responseObserver) {
        String key = request.getKey();
        log.debug("get: key={}", key);
        try {
            List<?> row = repository.get(key);
            if (row == null) {
                log.debug("get: not found, key={}", key);
                responseObserver.onError(
                        Status.NOT_FOUND
                                .withDescription("Key not found: " + key)
                                .asRuntimeException()
                );
                return;
            }
            log.debug("get: success, key={}", key);
            responseObserver.onNext(buildResponse(row));
            responseObserver.onCompleted();
        } catch (Exception e) {
            log.error("get: failed for key={}", key, e);
            responseObserver.onError(
                    Status.INTERNAL.withDescription(e.getMessage()).withCause(e).asRuntimeException()
            );
        }
    }

    /**
     * Удаляет запись по ключу
     * Если ключ не найден - возвращает статус NOT_FOUND
     * Возвращает удалённую запись
     */
    @Override
    public void delete(KeyRequest request, StreamObserver<KVResponse> responseObserver) {
        String key = request.getKey();
        log.debug("delete: key={}", key);
        try {
            List<?> row = repository.delete(key);
            if (row == null) {
                log.debug("delete: not found, key={}", key);
                responseObserver.onError(
                        Status.NOT_FOUND
                                .withDescription("Key not found: " + key)
                                .asRuntimeException()
                );
                return;
            }
            log.debug("delete: success, key={}", key);
            responseObserver.onNext(buildResponse(row));
            responseObserver.onCompleted();
        } catch (Exception e) {
            log.error("delete: failed for key={}", key, e);
            responseObserver.onError(
                    Status.INTERNAL.withDescription(e.getMessage()).withCause(e).asRuntimeException()
            );
        }
    }

    /**
     * Стримит записи в диапазоне ключей [keySince, keyTo] включительно
     * Использует keyset-пагинацию в репозитории - каждый кортеж отправляется
     * клиенту сразу
     */
    @Override
    public void range(RangeRequest request, StreamObserver<KVResponse> responseObserver) {
        String keySince = request.getKeySince();
        String keyTo = request.getKeyTo();
        log.debug("range: keySince={}, keyTo={}", keySince, keyTo);
        try {
            long[] counter = {0}; // массив чтобы использовать внутри лямбды
            repository.range(keySince, keyTo, row -> {
                responseObserver.onNext(buildResponse(row));
                counter[0]++;
            });
            log.debug("range: completed, sent {} records, keySince={}, keyTo={}", counter[0], keySince, keyTo);
            responseObserver.onCompleted();
        } catch (Exception e) {
            log.error("range: failed, keySince={}, keyTo={}", keySince, keyTo, e);
            responseObserver.onError(
                    Status.INTERNAL.withDescription(e.getMessage()).withCause(e).asRuntimeException()
            );
        }
    }

    /**
     * Возвращает общее количество записей в хранилище
     */
    @Override
    public void count(Empty request, StreamObserver<CountResponse> responseObserver) {
        log.debug("count: called");
        try {
            long count = repository.count();
            log.debug("count: result={}", count);
            responseObserver.onNext(CountResponse.newBuilder().setCount(count).build());
            responseObserver.onCompleted();
        } catch (Exception e) {
            log.error("count: failed", e);
            responseObserver.onError(
                    Status.INTERNAL.withDescription(e.getMessage()).withCause(e).asRuntimeException()
            );
        }
    }

    /**
     * Конвертирует кортеж Tarantool [key, value] в proto-ответ KVResponse
     * Если value равен null - поле value в KVPair остаётся absent
     */
    private KVResponse buildResponse(List<?> row) {
        if (row == null || row.isEmpty()) {
            return KVResponse.newBuilder().build();
        }
        String key = (String) row.get(0);
        KVPair.Builder kvBuilder = KVPair.newBuilder().setKey(key);
        Object rawValue = row.size() > 1 ? row.get(1) : null;
        if (rawValue != null) {
            if (rawValue instanceof byte[] bytes) {
                kvBuilder.setValue(ByteString.copyFrom(bytes));
            } else if (rawValue instanceof ByteString bs) {
                kvBuilder.setValue(bs);
            }
        }
        return KVResponse.newBuilder().setKv(kvBuilder.build()).build();
    }
}