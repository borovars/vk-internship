package com.example.tarantoolGrpc;

import io.tarantool.client.box.TarantoolBoxClient;
import io.tarantool.client.box.TarantoolBoxSpace;
import io.tarantool.client.box.options.SelectOptions;
import io.tarantool.core.protocol.BoxIterator;
import io.tarantool.mapping.SelectResponse;
import io.tarantool.mapping.Tuple;
import org.springframework.stereotype.Repository;

import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

@Repository
public class KVRepository {

    private static final int PAGE_SIZE = 1000;

    private final TarantoolBoxClient client;

    public KVRepository(TarantoolBoxClient client) {
        this.client = client;
    }

    private TarantoolBoxSpace space() {
        return client.space("KV");
    }

    /**
     * put(key, value) — replace работает как upsert: вставляет или перезаписывает.
     * value может быть null (nullable varbinary в Tarantool).
     * Кортеж = [key, value], порядок полей совпадает со схемой спейса.
     */
    public List<?> put(String key, byte[] value) {
        // Arrays.asList допускает null-элементы
        List<Object> tuple = Arrays.asList(key, value);
        Tuple<List<?>> result = space().replace(tuple).join();
        return result != null ? result.get() : null;
    }

    /**
     * get(key) — точный поиск по первичному ключу.
     * Возвращает кортеж [key, value] или null если не найдено.
     */
    public List<?> get(String key) {
        SelectOptions opts = SelectOptions.builder()
                .withIterator(BoxIterator.EQ)
                .withLimit(1)
                .build();
        SelectResponse<List<Tuple<List<?>>>> response =
                space().select(List.of(key), opts).join();
        List<Tuple<List<?>>> tuples = response.get();
        if (tuples == null || tuples.isEmpty()) {
            return null;
        }
        return tuples.getFirst().get();
    }

    /**
     * delete(key) — удаление по первичному ключу.
     * Возвращает удалённый кортеж или null.
     */
    public List<?> delete(String key) {
        Tuple<List<?>> result = space().delete(List.of(key)).join();
        return result != null ? result.get() : null;
    }

    /**
     * range(keySince, keyTo) — стриминговый обход диапазона.
     * <p>
     * Алгоритм keyset-пагинации (O(N) по данным, не O(N²)):
     * 1. Первый батч: SELECT с iterator=GE от keySince
     * 2. Следующий батч: SELECT с iterator=GT от последнего ключа предыдущего батча
     * 3. Стоп: пустой результат ИЛИ первый ключ > keyTo
     * <p>
     * Consumer<List<?>> - колбэк, который вызывается для каждого кортежа.
     * Это позволяет KvGrpcService сразу стримить ответ клиенту, не накапливая всё в памяти.
     */
    public void range(String keySince, String keyTo, Consumer<List<?>> tupleConsumer) {
        String currentKey = keySince;
        BoxIterator iterator = BoxIterator.GE; // первый запрос: >= keySince

        while (true) {
            SelectOptions opts = SelectOptions.builder()
                    .withIterator(iterator)
                    .withLimit(PAGE_SIZE)
                    .build();

            SelectResponse<List<Tuple<List<?>>>> response =
                    space().select(List.of(currentKey), opts).join();

            List<Tuple<List<?>>> batch = response.get();
            if (batch == null || batch.isEmpty()) {
                break; // больше данных нет
            }

            String lastKey = null;
            for (Tuple<List<?>> tuple : batch) {
                List<?> row = tuple.get();
                String rowKey = (String) row.getFirst();

                // Строки сравниваются лексикографически (как в Tarantool для type='string')
                if (rowKey.compareTo(keyTo) > 0) {
                    return; // вышли за правую границу — стоп
                }

                tupleConsumer.accept(row);
                lastKey = rowKey;
            }

            if (batch.size() < PAGE_SIZE) {
                break; // получили меньше чем лимит — данные закончились
            }

            // Следующая страница: GT от последнего ключа (не включая его повторно)
            currentKey = lastKey;
            iterator = BoxIterator.GT;
        }
    }

    /**
     * count() — количество записей.
     * Вызываем Lua-функцию kv_count() через iproto call.
     * box.space.KV:count() работает эффективно через индекс.
     */
    public long count() {
        var response = client.call("kv_count").join();
        List<?> result = response.get();
        // Tarantool возвращает [[N]] — двойной список из-за iproto-упаковки
        if (result == null || result.isEmpty()) return 0;
        Object first = result.getFirst();
        if (first instanceof List<?> inner) {
            return ((Number) inner.getFirst()).longValue();
        }
        return ((Number) first).longValue();
    }
}
