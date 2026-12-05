/*
 * JGrapes Event Driven Framework
 * Copyright (C) 2026 Michael N. Lipp
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU Affero General Public License for more details.
 *
 * You should have a copy of the GNU Affero General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package org.jgrapes.io.util;

import java.io.ByteArrayOutputStream;
import java.io.CharArrayWriter;
import java.nio.Buffer;
import java.nio.ByteBuffer;

/**
 * The Class InputCollector.
 *
 * Collects input as either bytes or characters. The type is determined
 * by the first invocation of {@link #feed(ManagedBuffer)}. Subsequent
 * calls with a different buffer type throw an
 * {@link IllegalArgumentException}.
 */
public class InputCollector implements InputConsumer {

    /**
     * The collected type.
     */
    public enum CollectedType {
        /** No data has been fed yet. */
        UNDEFINED,
        /** The collected data is binary. */
        BINARY,
        /** The collected data is character text. */
        TEXT;
    }

    private CollectedType type = CollectedType.UNDEFINED;
    private final ByteArrayOutputStream byteCollected
        = new ByteArrayOutputStream();
    private final CharArrayWriter charCollected = new CharArrayWriter();

    /**
     * Initializes a new input collector.
     */
    public InputCollector() {
        // Make javadoc happy.
    }

    @Override
    public <W extends Buffer> void feed(ManagedBuffer<W> buffer) {
        if (buffer == null) {
            return;
        }

        CollectedType incoming;
        if (buffer.backingBuffer() instanceof ByteBuffer) {
            incoming = CollectedType.BINARY;
        } else if (buffer.backingBuffer() instanceof java.nio.CharBuffer) {
            incoming = CollectedType.TEXT;
        } else {
            throw new IllegalArgumentException("Unsupported buffer type: "
                + buffer.backingBuffer().getClass().getName());
        }

        if (type != CollectedType.UNDEFINED && type != incoming) {
            throw new IllegalArgumentException(
                "Buffer type mismatch: already collecting "
                    + type + " data, got " + incoming);
        }
        type = incoming;

        if (incoming == CollectedType.BINARY) {
            ByteBuffer byteBuf = (ByteBuffer) buffer.backingBuffer();
            byte[] bytes = new byte[byteBuf.remaining()];
            byteBuf.get(bytes);
            byteCollected.write(bytes, 0, bytes.length);
        } else {
            java.nio.CharBuffer charBuf
                = (java.nio.CharBuffer) buffer.backingBuffer();
            char[] chars = new char[charBuf.remaining()];
            charBuf.get(chars);
            charCollected.write(chars, 0, chars.length);
        }
    }

    /**
     * Return the collected type, or {@code UNDEFINED} if no data
     * has been fed yet.
     *
     * @return the collected type
     */
    public CollectedType collectedType() {
        return type;
    }

    /**
     * Return the collected binary data.
     *
     * @return the collected bytes
     * @throws IllegalStateException if the collected type is {@code TEXT}
     * or no data has been fed
     */
    public byte[] collectedBytes() {
        if (type == CollectedType.UNDEFINED
            || type == CollectedType.TEXT) {
            throw new IllegalStateException(
                "No binary data collected, type is " + type);
        }
        return byteCollected.toByteArray();
    }

    /**
     * Return the collected text.
     *
     * @return the collected text
     * @throws IllegalStateException if the collected type is {@code BINARY}
     * or no data has been fed
     */
    public String collectedText() {
        if (type == CollectedType.UNDEFINED
            || type == CollectedType.BINARY) {
            throw new IllegalStateException(
                "No text data collected, type is " + type);
        }
        return charCollected.toString();
    }
}
