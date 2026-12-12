package com.minecaftnetwork.core.velocity.auth;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Pregunta a Mojang si un nombre es de una cuenta original y cuál es su UUID. */
public final class MojangLookup {

    public enum Status { FOUND, NOT_FOUND, ERROR }

    public record Result(Status status, UUID uuid) {
        public boolean found() {
            return status == Status.FOUND;
        }
    }

    private static final Result NOT_FOUND = new Result(Status.NOT_FOUND, null);
    private static final Result ERROR = new Result(Status.ERROR, null);

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();

    public CompletableFuture<Result> lookup(String name) {
        if (!AuthRules.validJavaName(name)) {
            return CompletableFuture.completedFuture(NOT_FOUND);
        }
        HttpRequest req = HttpRequest.newBuilder(URI.create("https://api.mojang.com/users/profiles/minecraft/" + name))
                .timeout(Duration.ofSeconds(5))
                .header("Accept", "application/json")
                .GET().build();
        return http.sendAsync(req, HttpResponse.BodyHandlers.ofString())
                .thenApply(res -> {
                    if (res.statusCode() == 204 || res.statusCode() == 404) {
                        return NOT_FOUND;
                    }
                    if (res.statusCode() != 200) {
                        return ERROR;
                    }
                    JsonObject json = JsonParser.parseString(res.body()).getAsJsonObject();
                    return new Result(Status.FOUND, AuthRules.mojangId(json.get("id").getAsString()));
                })
                .exceptionally(e -> ERROR);
    }
}
