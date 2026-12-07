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

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.InterruptedIOException;
import java.io.OutputStream;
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
 * is encoded using the charset. Only one of the two accessors may be
 * used; a subsequent call to the other throws an
 * {@link IllegalStateException}.
 *
 * This class is intended to be used as a pipe between two threads. One
 * thread feeds the data (usually obtained from
 * {@link org.jgrapes.io.events.Input} events), the other thread reads
 * from the returned {@code InputStream} or {@code Reader}. Feeding
 * blocks until a consumer has called {@link #inputStream()}
 * or {@link #reader()} or while the pipe's internal buffer is full.
 *
 * Reading, as well as {@link #inputType()}, blocks until the
 * first buffer has been fed, because only then it is known which type
 * of output is supported.
 */
@SuppressWarnings("PMD.AvoidSynchronizedStatement")
public class InputStreamer implements InputConsumer, Closeable {

    /**
     * The detected input type.
     */
    public enum InputType {
        /** No data has been fed yet. */
        PENDING,
        /** The first feed was `null`, so no type could be determined. */
        UNDEFINED,
        /** The provided data is binary. */
        BINARY,
        /** The provided data is character text. */
        TEXT;
    }

    private final Object lock = new Object();
    private InputType inputType = InputType.PENDING;
    private boolean closed;
    private Charset charset;
    private OutputStream byteOutput;
    private InputStream byteInput;
    private Writer charWriter;
    private Reader charReader;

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
            if (inputType != InputType.PENDING) {
                throw new IllegalStateException(
                    "Charset cannot be set after data has been fed.");
            }
            this.charset = Objects.requireNonNull(charset);
            return this;
        }
    }

    /**
     * Feed data to the streamer. The first invocation with a non-`null`
     * buffer determines the type of the input data (see {@link #inputType()}).
     *
     * A call blocks while neither {@link #inputStream()} nor
     * {@link #reader()} have been called or while the pipe's internal
     * buffer is full. The buffer passed as argument is locked (see
     * {@link ManagedBuffer#lockBuffer()}) until its content has been
     * copied to the pipe.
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
            try {
                if (closed) {
                    return;
                }
                if (inputType == InputType.PENDING) {
                    inputType = inputType(buffer);
                    // Consumers may be waiting for type information
                    lock.notifyAll();
                }
                if (buffer != null && inputType(buffer) != inputType) {
                    throw new IllegalArgumentException(
                        "Buffer type may not change");

                }

                // We need pipes to be able to continue. Check for
                // consumer ends, because for initial null-feed, only
                // these are created.
                while (byteInput == null && charReader == null
                    && !closed) {
                    waitOnLock();
                }
                if (closed) {
                    // Has been closed while waiting, happens if no pipes
                    // can be created (provided and requested mismatch
                    // and no charset) or when closed before inputStream()
                    // or reader().
                    return;
                }
                if (buffer == null) {
                    close();
                    return;
                }
                buffer.lockBuffer();
                writeToPipe(buffer);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            } finally {
                if (buffer != null) {
                    buffer.unlockBuffer();
                }
            }
        }
    }

    /**
     * Close the streamer. After this call, further calls to
     * {@link #feed(ManagedBuffer)} are no-ops, and the reader
     * receives end of stream after any data still available has
     * been consumed.
     */
    @Override
    public void close() throws IOException {
        synchronized (lock) {
            if (closed) {
                return;
            }
            if (byteOutput != null) {
                byteOutput.close();
            }
            if (charWriter != null) {
                charWriter.close();
            }
            closed = true;

            // In case we close before inputStream() or reader(),
            // a pending feed() must be notified and be able to continue.
            if (inputType == InputType.PENDING) {
                inputType = InputType.UNDEFINED;
            }
            lock.notifyAll();
        }
    }

    private InputType inputType(ManagedBuffer<?> buffer) {
        if (buffer == null) {
            return InputType.UNDEFINED;
        }
        Buffer backing = buffer.backingBuffer();
        if (backing instanceof ByteBuffer) {
            return InputType.BINARY;
        }
        if (backing instanceof CharBuffer) {
            return InputType.TEXT;
        }
        throw new IllegalArgumentException("Unsupported buffer type: "
            + backing.getClass().getName());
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
            while (inputType == InputType.PENDING) {
                waitOnLock();
            }
            return inputType;
        }
    }

    private void writeToPipe(ManagedBuffer<? extends Buffer> buffer)
            throws IOException {
        switch (inputType(buffer)) {
        case BINARY:
            if (byteOutput != null) {
                writeBytes((ByteBuffer) buffer.backingBuffer());
            }
            break;
        case TEXT:
            if (charWriter != null) {
                writeChars((CharBuffer) buffer.backingBuffer());
            }
            break;
        default:
            break;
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

    private void writeBytes(ByteBuffer buffer) {
        int remaining = buffer.remaining();
        if (remaining == 0) {
            return;
        }
        try {
            if (buffer.hasArray()) {
                byteOutput.write(buffer.array(),
                    buffer.arrayOffset() + buffer.position(), remaining);
            } else {
                byte[] bytes = new byte[remaining];
                buffer.get(bytes);
                byteOutput.write(bytes, 0, remaining);
            }
        } catch (IOException e) { // NOPMD
            // This can only happen if pipes have been closed (by the
            // consumer). In this case it is okay to discard the data.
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
     * text and no charset has been set, or if {@link #reader()} has
     * been called already
     */
    public InputStream inputStream() throws IOException {
        synchronized (lock) {
            while (inputType == InputType.PENDING && !closed) {
                waitOnLock();
            }
            if (byteInput != null) {
                return byteInput;
            }
            if (charReader != null) {
                throw new IllegalStateException("Data is provided by reader");
            }

            // Need to create byte reader/writer
            if (inputType == InputType.UNDEFINED) {
                byteInput = InputStream.nullInputStream();
            } else if (inputType == InputType.BINARY) {
                // Straight forward
                @SuppressWarnings({ "PMD.CloseResource",
                    "PMD.AvoidDuplicateLiterals" })
                var output = new PipedOutputStream();
                byteOutput = output;
                byteInput = new PipedInputStream(output);
            } else if (inputType == InputType.TEXT && charset != null) {
                // Convert text to binary
                @SuppressWarnings("PMD.CloseResource")
                var output = new PipedOutputStream();
                charWriter = new OutputStreamWriter(output, charset);
                byteInput = new PipedInputStream(output);
            } else {
                closed = true;
                // feed may be waiting for pipes
                lock.notifyAll();
                throw new IllegalStateException("Cannot create input stream");
            }

            // feed may be waiting for pipes
            lock.notifyAll();
            return byteInput;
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
     * no charset has been set, or if {@link #inputStream()} has been
     * called already
     */
    public Reader reader() throws IOException {
        synchronized (lock) {
            while (inputType == InputType.PENDING && !closed) {
                waitOnLock();
            }
            if (charReader != null) {
                return charReader;
            }
            if (byteInput != null) {
                throw new IllegalStateException(
                    "Data is provided by inputStream()");
            }

            // Need to create char reader/writer
            if (inputType == InputType.UNDEFINED) {
                charReader = Reader.nullReader();
            } else if (inputType == InputType.TEXT) {
                // Straight forward
                @SuppressWarnings("PMD.CloseResource")
                var output = new PipedWriter();
                charWriter = output;
                charReader = new PipedReader(output);
            } else if (inputType == InputType.BINARY && charset != null) {
                // Convert binary to text
                @SuppressWarnings("PMD.CloseResource")
                var output = new PipedOutputStream();
                byteOutput = output;
                charReader = new InputStreamReader(new PipedInputStream(output),
                    charset);
            } else {
                closed = true;
                // feed may be waiting for pipes
                lock.notifyAll();
                throw new IllegalStateException("Cannot create reader");
            }

            // feed may be waiting for pipes
            lock.notifyAll();
            return charReader;
        }
    }
}
