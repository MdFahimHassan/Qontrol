package com.quizapp.game.store;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputFilter;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.util.Base64;

/**
 * Turns game objects into text for Redis and back (Java serialization + Base64, so Redis only
 * ever holds plain strings and the project needs no extra JSON setup).
 *
 * Reading uses an allow-list filter: only our own classes and basic java.lang / java.util types
 * may be created, so even a tampered Redis value cannot instantiate anything dangerous.
 */
public final class GameCodec {

    private static final ObjectInputFilter FILTER = ObjectInputFilter.Config.createFilter(
            "com.quizapp.**;java.lang.*;java.util.*;maxdepth=50;maxarray=100000;maxrefs=500000;!*");

    private GameCodec() {}

    public static String encode(Serializable value) {
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
             ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(value);
            out.flush();
            return Base64.getEncoder().encodeToString(bytes.toByteArray());
        } catch (IOException e) {
            throw new IllegalStateException("Could not encode " + value.getClass().getSimpleName(), e);
        }
    }

    public static <T> T decode(String text, Class<T> type) {
        try (ObjectInputStream in = new ObjectInputStream(
                new ByteArrayInputStream(Base64.getDecoder().decode(text)))) {
            in.setObjectInputFilter(FILTER);
            return type.cast(in.readObject());
        } catch (IOException | ClassNotFoundException | ClassCastException | IllegalArgumentException e) {
            throw new IllegalStateException("Could not decode " + type.getSimpleName(), e);
        }
    }
}