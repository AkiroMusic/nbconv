package com.akiromusic.nbconv.nbt;

/**
 * Thrown when a byte stream does not contain valid NBT under the selected reading mode.
 */
public class NbtException extends Exception {
    public NbtException(String message) {
        super(message);
    }

    public NbtException(String message, Throwable cause) {
        super(message, cause);
    }
}
