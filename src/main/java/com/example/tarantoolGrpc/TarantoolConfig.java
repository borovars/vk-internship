package com.example.tarantoolGrpc;

import io.tarantool.client.box.TarantoolBoxClient;
import io.tarantool.client.factory.TarantoolFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class TarantoolConfig {

    @Value("${tarantool.host:localhost}")
    private String host;

    @Value("${tarantool.port:3301}")
    private int port;

    @Value("${tarantool.user:spider}")
    private String user;

    @Value("${tarantool.password:spider}")
    private String password;

    @Bean
    public TarantoolBoxClient tarantoolBoxClient() throws Exception {
        return TarantoolFactory.box()
                .withHost(host)
                .withPort(port)
                .withUser(user)
                .withPassword(password)
                .build();
    }
}
