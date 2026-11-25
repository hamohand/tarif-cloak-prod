package com.muhend.backend.auth.local;

/**
 * Levée lorsqu'un email ou nom d'utilisateur local est déjà utilisé.
 */
public class LocalUserAlreadyExistsException extends RuntimeException {

    public LocalUserAlreadyExistsException(String message) {
        super(message);
    }
}
