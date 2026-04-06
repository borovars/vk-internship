package com.example.tarantoolGrpc;

import io.tarantool.client.box.TarantoolBoxClient;
import io.tarantool.client.factory.TarantoolFactory;
import org.junit.jupiter.api.*;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@Testcontainers
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
public class KVRepositoryIntegrationTest {

    @Container
    static GenericContainer<?> tarantool = new GenericContainer<>("tarantool/tarantool:3.2")
            .withExposedPorts(3301)
            // Монтируем наш init.lua внутрь контейнера
            .withCopyFileToContainer(
                    MountableFile.forClasspathResource("init.lua"),
                    "/opt/tarantool/init.lua"
            )
            .withCommand("tarantool /opt/tarantool/init.lua")
            // Ждём пока в логах появится "entering the event loop"
            .waitingFor(
                    Wait.forLogMessage(".*entering the event loop.*", 1)
                            .withStartupTimeout(Duration.ofSeconds(30))
            );

    private static TarantoolBoxClient client;
    private static KVRepository repository;

    @BeforeAll
    static void setUp() throws Exception {
        client = TarantoolFactory.box()
                .withHost(tarantool.getHost())
                .withPort(tarantool.getMappedPort(3301))
                .withUser("spider")
                .withPassword("spider")
                .build();
        repository = new KVRepository(client);
    }

    @AfterAll
    static void tearDown() throws Exception {
        if (client != null) {
            client.close();
        }
    }

    // Очищаем данные перед каждым тестом чтобы тесты были изолированы
    @BeforeEach
    void cleanUp() {
        // Удаляем известные ключи, которые могут остаться от других тестов
        List.of("key1", "key2", "key3", "key-null", "a", "b", "c", "d", "e")
                .forEach(k -> {
                    try {
                        repository.delete(k);
                    } catch (Exception ignored) {
                    }
                });
    }

    // ─── PUT + GET ───────────────────────────────────────────────────────────

    @Test
    @Order(1)
    void put_thenGet_returnsStoredValue() {
        byte[] value = "hello tarantool".getBytes();

        repository.put("key1", value);
        List<?> result = repository.get("key1");

        assertNotNull(result);
        assertEquals("key1", result.get(0));
        assertArrayEquals(value, (byte[]) result.get(1));
    }

    @Test
    @Order(2)
    void put_existingKey_overwritesValue() {
        repository.put("key1", "first".getBytes());
        repository.put("key1", "second".getBytes()); // перезапись

        List<?> result = repository.get("key1");

        assertNotNull(result);
        assertArrayEquals("second".getBytes(), (byte[]) result.get(1));
    }

    @Test
    @Order(3)
    void put_nullValue_storesNull() {
        repository.put("key-null", null);

        List<?> result = repository.get("key-null");

        assertNotNull(result, "запись должна существовать");
        assertEquals("key-null", result.get(0));
        assertNull(result.get(1), "value должен быть null");
    }

    @Test
    @Order(4)
    void put_nullValue_thenOverwriteWithRealValue() {
        repository.put("key1", null);
        repository.put("key1", "now-has-value".getBytes());

        List<?> result = repository.get("key1");

        assertNotNull(result);
        assertArrayEquals("now-has-value".getBytes(), (byte[]) result.get(1));
    }

    // ─── GET ─────────────────────────────────────────────────────────────────

    @Test
    @Order(5)
    void get_missingKey_returnsNull() {
        List<?> result = repository.get("does-not-exist");
        assertNull(result);
    }

    // ─── DELETE ──────────────────────────────────────────────────────────────

    @Test
    @Order(6)
    void delete_existingKey_removesRecord() {
        repository.put("key1", "val".getBytes());

        List<?> deleted = repository.delete("key1");
        List<?> afterDelete = repository.get("key1");

        assertNotNull(deleted, "delete должен вернуть удалённую запись");
        assertEquals("key1", deleted.get(0));
        assertNull(afterDelete, "после удаления get должен вернуть null");
    }

    @Test
    @Order(7)
    void delete_missingKey_returnsNull() {
        List<?> result = repository.delete("never-existed");
        assertNull(result);
    }

    @Test
    @Order(8)
    void delete_keyWithNullValue_removesRecord() {
        repository.put("key-null", null);

        List<?> deleted = repository.delete("key-null");

        assertNotNull(deleted);
        assertNull(deleted.get(1));
        assertNull(repository.get("key-null"));
    }

    // ─── RANGE ───────────────────────────────────────────────────────────────

    @Test
    @Order(9)
    void range_returnsOnlyKeysInBounds() {
        repository.put("a", "va".getBytes());
        repository.put("b", "vb".getBytes());
        repository.put("c", "vc".getBytes());
        repository.put("d", "vd".getBytes());
        repository.put("e", "ve".getBytes());

        List<List<?>> collected = new java.util.ArrayList<>();
        repository.range("b", "d", collected::add);

        assertEquals(3, collected.size(), "ожидаем b, c, d");
        assertEquals("b", collected.get(0).get(0));
        assertEquals("c", collected.get(1).get(0));
        assertEquals("d", collected.get(2).get(0));
    }

    @Test
    @Order(10)
    void range_noMatchingKeys_returnsEmpty() {
        repository.put("a", "va".getBytes());
        repository.put("e", "ve".getBytes());

        List<List<?>> collected = new java.util.ArrayList<>();
        repository.range("b", "d", collected::add);

        assertTrue(collected.isEmpty());
    }

    @Test
    @Order(11)
    void range_singleKey_returnsThatKey() {
        repository.put("b", "vb".getBytes());

        List<List<?>> collected = new java.util.ArrayList<>();
        repository.range("b", "b", collected::add);

        assertEquals(1, collected.size());
        assertEquals("b", collected.get(0).get(0));
    }

    @Test
    @Order(12)
    void range_withNullValues_streamsCorrectly() {
        repository.put("b", null);
        repository.put("c", "vc".getBytes());

        List<List<?>> collected = new java.util.ArrayList<>();
        repository.range("b", "c", collected::add);

        assertEquals(2, collected.size());
        assertNull(collected.get(0).get(1));
        assertArrayEquals("vc".getBytes(), (byte[]) collected.get(1).get(1));
    }

    // ─── COUNT ───────────────────────────────────────────────────────────────

    @Test
    @Order(13)
    void count_emptySpace_returnsZero() {
        // cleanUp() уже удалил тестовые ключи
        long count = repository.count();
        assertEquals(0L, count);
    }

    @Test
    @Order(14)
    void count_afterPuts_returnsCorrectCount() {
        repository.put("key1", "v1".getBytes());
        repository.put("key2", "v2".getBytes());
        repository.put("key3", "v3".getBytes());

        long count = repository.count();

        assertEquals(3L, count);
    }

    @Test
    @Order(15)
    void count_afterPutAndDelete_decrements() {
        repository.put("key1", "v1".getBytes());
        repository.put("key2", "v2".getBytes());
        repository.delete("key1");

        long count = repository.count();

        assertEquals(1L, count);
    }
}
