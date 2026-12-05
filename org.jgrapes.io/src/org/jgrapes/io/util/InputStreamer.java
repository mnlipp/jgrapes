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

import java.io.ByteArrayInputStream;
import java.io.CharArrayReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.InterruptedIOException;
import java.io.OutputStreamWriter;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.io.PipedReader;
import java.io.PipedWriter;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.util.Objects;

/**
 * The Class InputStreamer.
 *
 * Accepts input from {@link ManagedBuffer}s backed by {@link ByteBuffer}
 * or {@link CharBuffer} and provides it to a consumer running in another
 * thread as soon as it has been fed (see {@link #feed(ManagedBuffer)}).
 *
 * The type of the provided data is determined by the first invocation
 * of {@link #feed(ManagedBuffer)} with a non-`null` buffer. Subsequent
 * calls with a different buffer type throw an
 * {@link IllegalArgumentException}.
 *
 * The provided data can be accessed as an {@link InputStream} via
 * {@link #inputStream()} or as a {@link Reader} via {@link #reader()}:
 * binary data (fed as `ManagedBuffer<ByteBuffer>`) is provided as
 * {@code InputStream}, character text (fed as
 * `ManagedBuffer<CharBuffer>`) is provided as {@code Reader}. If a
 * charset has been set via {@link #charset(Charset)} before the first
 * feed, both accessors are available regardless of the fed buffer
 * type: binary data is decoded using the charset, and character text
 * is encoded using the charset.
 *
 * Both accessors, as well as {@link #inputType()}, block until the
 * first buffer has been fed, because only then it is known which type
 * of output is supported.
 *
 * This class is intended to be used as a pipe between two threads. One
 * thread feeds the data (usually obtained from
 * {@link org.jgrapes.io.events.Input} events), the other thread reads
 * from the returned {@code InputStream} or {@code Reader}. Feeding
 * blocks while the pipe's internal buffer is full, which limits the
 * amount of data that can be provided ahead of its consumption.
 *
 * Note that {@link #inputStream()} and {@link #reader()} provide
 * views on the same data. If both are available (see above), do not
 * read from both at the same time.
 */
@SuppressWarnings("PMD.AvoidSynchronizedStatement")
public class InputStreamer implements InputConsumer {

    /**
     * The detected input type.
     */
    public enum InputType {
        /** No data has been fed yet. */
        UNDEFINED,
        /** The provided data is binary. */
        BINARY,
        /** The provided data is character text. */
        TEXT;
    }

    private final Object lock = new Object();
    private InputType inputType = InputType.UNDEFINED;
    private boolean endOfFeed;
    private boolean closed;
    private Charset charset;
    private boolean writeSidesClosed;
    private PipedOutputStream byteWriter;
    private PipedInputStream byteReader;
    private Writer charWriter;
    private PipedReader charReader;
    private InputStream providedStream;
    private Reader providedReader;

    /**
     * Instantiates a new input streamer.
     */
    public InputStreamer() {
        // Make javadoc happy.
    }

    /**
     * Sets the charset used for transcoding the provided data (see
     * the class documentation). Must be invoked before the first
     * invocation of {@link #feed(ManagedBuffer)}.
     *
     * @param charset the charset
     * @return the input streamer for easy chaining
     * @throws IllegalStateException if a buffer has been fed already
     */
    public InputStreamer charset(Charset charset) {
        synchronized (lock) {
            if (inputType != InputType.UNDEFINED) {
                throw new IllegalStateException(
                    "Charset cannot be set after data has been fed.");
            }
            this.charset = Objects.requireNonNull(charset);
            return this;
        }
    }

    /**
     * Feed data to the streamer. The call blocks while the pipe's
     * internal buffer is full. The buffer passed as argument is
     * locked (see {@link ManagedBuffer#lockBuffer()}) until its
     * content has been copied to the pipe.
     *
     * The first invocation with a non-`null` buffer determines the
     * type of the input data (see {@link #inputType()}).
     *
     * Calling this method with `null` indicates the end of the feed.
     * After any data still available has been consumed, further reads
     * from the returned {@code InputStream} or {@code Reader} return
     * end of stream.
     *
     * @param buffer the buffer
     */
    @Override
    public <W extends Buffer> void feed(ManagedBuffer<W> buffer) {
        synchronized (lock) {
            if (buffer == null) {
                endFeed();
                return;
            }
            if (closed || endOfFeed) {
                return;
            }
            InputType incoming;
            Buffer backing = buffer.backingBuffer();
            if (backing instanceof ByteBuffer) {
                incoming = InputType.BINARY;
            } else if (backing instanceof CharBuffer) {
                incoming = InputType.TEXT;
            } else {
                throw new IllegalArgumentException("Unsupported buffer type: "
                    + backing.getClass().getName());
            }

            if (inputType != InputType.UNDEFINED && inputType != incoming) {
                throw new IllegalArgumentException(
                    "Buffer type mismatch: already providing "
                        + inputType + " data, got " + incoming);
            }
            try {
                buffer.lockBuffer();
                if (inputType == InputType.UNDEFINED) {
                    inputType = incoming;
                    createPipes();
                    lock.notifyAll();
                }
                writeToPipe(buffer);
            } catch (IOException e) {
                endFeed();
                throw new UncheckedIOException(e);
            } finally {
                buffer.unlockBuffer();
            }
        }
    }

    /**
     * Return the provided data as an {@link InputStream}.
     *
     * This method blocks until the first buffer has been fed, because
     * only then it is known whether the provided data can be accessed
     * as {@code InputStream} at all.
     *
     * @return the input stream
     * @throws IOException if the wait is interrupted
     * @throws IllegalStateException if the provided data is character
     * text and no charset has been set
     */
    public InputStream inputStream() throws IOException {
        synchronized (lock) {
            while (byteReader == null && charWriter == null
                && !endOfFeed && !closed) {
                waitOnLock();
            }
            if (providedStream != null) {
                return providedStream;
            }
            if (byteReader != null) {
                providedStream = byteReader;
                return byteReader;
            }
            if (charWriter != null) {
                throw new IllegalStateException(
                    "No binary data provided, type is " + inputType);
            }
            // The feed ended before any data was provided.
            providedStream = new ByteArrayInputStream(new byte[0]);
            return providedStream;
        }
    }

    /**
     * Return the provided data as a {@link Reader}.
     *
     * This method blocks until the first buffer has been fed, because
     * only then it is known whether the provided data can be accessed
     * as {@code Reader} at all.
     *
     * @return the reader
     * @throws IOException if the wait is interrupted
     * @throws IllegalStateException if the provided data is binary and
     * no charset has been set
     */
    public Reader reader() throws IOException {
        synchronized (lock) {
            while (byteReader == null && charWriter == null
                && !endOfFeed && !closed) {
                waitOnLock();
            }
            if (providedReader != null) {
                return providedReader;
            }
            if (charWriter instanceof PipedWriter) {
                providedReader = charReader;
                return charReader;
            }
            if (byteReader != null) {
                if (charset == null) {
                    throw new IllegalStateException(
                        "No charset set for decoding, type is " + inputType);
                }
                providedReader
                    = new InputStreamReader(byteReader, charset);
                return providedReader;
            }
            // The feed ended before any data was provided.
            providedReader = new CharArrayReader(new char[0]);
            return providedReader;
        }
    }

    /**
     * Return the type of the data fed to this streamer, or
     * {@link InputType#UNDEFINED} if the feed has
     * ended before any data was provided.
     *
     * This method blocks until the first buffer has been fed, because
     * only then the type of the provided data is known.
     *
     * @return the provided type
     * @throws IOException if the wait is interrupted
     */
    public InputType inputType() throws IOException {
        synchronized (lock) {
            while (inputType == InputType.UNDEFINED
                && !endOfFeed && !closed) {
                waitOnLock();
            }
            return inputType;
        }
    }

    /**
     * Close the streamer. After this call, further calls to
     * {@link #feed(ManagedBuffer)} are no-ops, and the reader
     * receives end of stream after any data still available has
     * been consumed.
     */
    public void close() throws IOException {
        synchronized (lock) {
            if (closed) {
                return;
            }
            closed = true;
            endFeed();
        }
    }

    private void createPipes() throws IOException {
        if (inputType == InputType.BINARY
            || charset != null) {
            byteWriter = new PipedOutputStream();
            byteReader = new PipedInputStream();
            byteWriter.connect(byteReader);
            if (inputType == InputType.TEXT) {
                charWriter = new OutputStreamWriter(byteWriter, charset);
            }
        } else {
            @SuppressWarnings("PMD.CloseResource")
            var writer = new PipedWriter();
            charReader = new PipedReader();
            writer.connect(charReader);
            charWriter = writer;
        }
    }

    private void writeToPipe(ManagedBuffer<? extends Buffer> buffer)
            throws IOException {
        if (charWriter != null) {
            writeChars((CharBuffer) buffer.backingBuffer());
        } else {
            writeBytes((ByteBuffer) buffer.backingBuffer());
        }
    }

    private void writeChars(CharBuffer buffer) throws IOException {
        int remaining = buffer.remaining();
        if (remaining == 0) {
            return;
        }
        if (buffer.hasArray()) {
            charWriter.write(buffer.array(),
                buffer.arrayOffset() + buffer.position(), remaining);
        } else {
            char[] chars = new char[remaining];
            buffer.get(chars);
            charWriter.write(chars, 0, remaining);
        }
    }

    private void writeBytes(ByteBuffer buffer) throws IOException {
        int remaining = buffer.remaining();
        if (remaining == 0) {
            return;
        }
        if (buffer.hasArray()) {
            byteWriter.write(buffer.array(),
                buffer.arrayOffset() + buffer.position(), remaining);
        } else {
            byte[] bytes = new byte[remaining];
            buffer.get(bytes);
            byteWriter.write(bytes, 0, remaining);
        }
    }

    private void endFeed() {
        endOfFeed = true;
        closeWriteSides();
        lock.notifyAll();
    }

    @SuppressWarnings("PMD.EmptyCatchBlock")
    private void closeWriteSides() {
        if (writeSidesClosed) {
            return;
        }
        writeSidesClosed = true;
        if (charWriter != null) {
            try {
                charWriter.close();
            } catch (IOException e) {
                // The write side is unusable anyway, the reader
                // gets end of stream.
            }
        }
        if (byteWriter != null) {
            try {
                byteWriter.close();
            } catch (IOException e) {
                // As above
            }
        }
    }

    @SuppressWarnings({ "PMD.PreserveStackTrace" })
    private void waitOnLock() throws InterruptedIOException {
        try {
            lock.wait();
        } catch (InterruptedException e) {
            var exc = new InterruptedIOException(e.getMessage());
            exc.setStackTrace(e.getStackTrace());
            throw exc;
        }
    }
}
