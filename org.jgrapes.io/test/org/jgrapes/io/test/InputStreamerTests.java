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

package org.jgrapes.io.test;

import java.io.IOException;
import java.io.Reader;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.ShortBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.jgrapes.core.Components;
import org.jgrapes.io.util.InputStreamer;
import org.jgrapes.io.util.InputStreamer.InputType;
import org.jgrapes.io.util.ManagedBuffer;
import org.jgrapes.io.util.ManagedBufferPool;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

@DisplayName("InputStreamer Tests")
class InputStreamerTests {

    private static ManagedBuffer<ByteBuffer> byteBuffer(byte... data) {
        return ManagedBuffer.wrap(ByteBuffer.wrap(data));
    }

    private static ManagedBuffer<ByteBuffer> byteBuffer(String text) {
        return byteBuffer(text.getBytes(StandardCharsets.UTF_8));
    }

    private static ManagedBuffer<CharBuffer> charBuffer(CharSequence text) {
        return ManagedBuffer.wrap(CharBuffer.wrap(text));
    }

    private static String readAll(Reader reader) throws IOException {
        var builder = new StringBuilder();
        char[] buffer = new char[4096];
        int read;
        while ((read = reader.read(buffer)) != -1) {
            builder.append(buffer, 0, read);
        }
        return builder.toString();
    }

    private static String readAllBytes(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }

    @Nested
    @DisplayName("providedType()")
    class ProvidedTypeTests {

        @Test
        @DisplayName("blocks until the first buffer is fed")
        void testBlocksUntilFirstFeed() throws Exception {
            var streamer = new InputStreamer();
            var done = new CountDownLatch(1);
            var result = new AtomicReference<InputType>();
            var thread = new Thread(() -> {
                try {
                    result.set(streamer.inputType());
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
                done.countDown();
            });
            thread.start();
            assertFalse(done.await(100, TimeUnit.MILLISECONDS),
                "providedType should block until the first feed");
            streamer.feed(byteBuffer("Hello"));
            assertTrue(done.await(2, TimeUnit.SECONDS));
            assertEquals(InputType.BINARY, result.get());
        }

        @Test
        @DisplayName("returns TEXT for CharBuffer data")
        void testText() throws IOException {
            var streamer = new InputStreamer();
            streamer.feed(charBuffer("Hello"));
            assertEquals(InputType.TEXT, streamer.inputType());
        }

        @Test
        @DisplayName("returns UNDEFINED if the feed ends without data")
        void testUndefinedAfterEmptyEndOfFeed() throws IOException {
            var streamer = new InputStreamer();
            streamer.feed((ManagedBuffer<?>) null);
            assertEquals(InputType.UNDEFINED,
                streamer.inputType());
        }
    }

    @Nested
    @DisplayName("Binary streaming")
    class BinaryStreaming {

        @Test
        @DisplayName("data fed before access is readable")
        void testFeedBeforeAccess() throws IOException {
            var streamer = new InputStreamer();
            streamer.feed(byteBuffer("Hello"));
            streamer.feed(byteBuffer(" World"));
            streamer.feed((ManagedBuffer<?>) null);
            assertEquals("Hello World", readAllBytes(
                streamer.inputStream().readAllBytes()));
        }

        @Test
        @DisplayName("inputStream blocks until the first buffer is fed")
        void testAccessBeforeFeed() throws Exception {
            var streamer = new InputStreamer();
            var done = new CountDownLatch(1);
            var result = new AtomicReference<String>();
            var error = new AtomicReference<Throwable>();
            var thread = new Thread(() -> {
                try {
                    result.set(readAllBytes(
                        streamer.inputStream().readAllBytes()));
                } catch (Throwable e) {
                    error.set(e);
                }
                done.countDown();
            });
            thread.start();
            assertFalse(done.await(100, TimeUnit.MILLISECONDS),
                "inputStream should block until the first feed");
            streamer.feed(byteBuffer("Streamed"));
            streamer.feed((ManagedBuffer<?>) null);
            assertTrue(done.await(2, TimeUnit.SECONDS));
            assertNull(error.get());
            assertEquals("Streamed", result.get());
        }

        @Test
        @DisplayName("only the remaining content of a buffer is provided")
        void testRemaining() throws IOException {
            var streamer = new InputStreamer();
            var buf = ByteBuffer.allocate(10);
            buf.put("HelloWorld".getBytes(StandardCharsets.UTF_8));
            buf.position(5);
            streamer.feed(ManagedBuffer.wrap(buf));
            streamer.feed((ManagedBuffer<?>) null);
            assertEquals("World", readAllBytes(
                streamer.inputStream().readAllBytes()));
        }

        @Test
        @DisplayName("binary data with null bytes is preserved")
        void testNullBytes() throws IOException {
            var streamer = new InputStreamer();
            byte[] data = { 0x48, 0x65, 0x00, 0x6c, 0x6c, 0x6f };
            streamer.feed(byteBuffer(data));
            streamer.feed((ManagedBuffer<?>) null);
            assertArrayEquals(data,
                streamer.inputStream().readAllBytes());
        }

        @Test
        @DisplayName("buffers are released as soon as their content "
            + "is copied")
        void testBufferReleasedAfterCopy() throws Exception {
            var streamer = new InputStreamer();
            var pool = new ManagedBufferPool<>(ManagedBuffer::new,
                () -> ByteBuffer.allocate(4096), 1).setName("Test");
            var data = pool.acquire();
            data.backingBuffer()
                .put("Hello".getBytes(StandardCharsets.UTF_8));
            data.backingBuffer().flip();
            streamer.feed(data);
            data.unlockBuffer();
            // The data has not been read yet, but the buffer must
            // already be back in the pool: acquire must not block.
            var thread = Thread.currentThread();
            var timer = Components.schedule(t -> thread.interrupt(),
                Duration.ofMillis(500));
            try {
                pool.acquire();
            } catch (InterruptedException e) {
                fail("Buffer was not released to the pool");
            } finally {
                timer.cancel();
            }
            streamer.feed((ManagedBuffer<?>) null);
            assertEquals("Hello", readAllBytes(
                streamer.inputStream().readAllBytes()));
        }

        @Test
        @DisplayName("concurrent feed and read")
        void testConcurrentFeedAndRead() throws Exception {
            var streamer = new InputStreamer();
            var done = new CountDownLatch(1);
            var result = new AtomicReference<String>();
            var thread = new Thread(() -> {
                try {
                    result.set(readAllBytes(
                        streamer.inputStream().readAllBytes()));
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
                done.countDown();
            });
            thread.start();
            streamer.feed(byteBuffer("Hello"));
            Thread.sleep(50);
            streamer.feed(byteBuffer(" World!"));
            Thread.sleep(50);
            streamer.feed((ManagedBuffer<?>) null);
            assertTrue(done.await(2, TimeUnit.SECONDS));
            assertEquals("Hello World!", result.get());
        }
    }

    @Nested
    @DisplayName("Text streaming")
    class TextStreaming {

        @Test
        @DisplayName("data fed before access is readable")
        void testFeedBeforeAccess() throws IOException {
            var streamer = new InputStreamer();
            streamer.feed(charBuffer("Hello"));
            streamer.feed(charBuffer(" World"));
            streamer.feed((ManagedBuffer<?>) null);
            assertEquals("Hello World", readAll(streamer.reader()));
        }

        @Test
        @DisplayName("reader blocks until the first buffer is fed")
        void testAccessBeforeFeed() throws Exception {
            var streamer = new InputStreamer();
            var done = new CountDownLatch(1);
            var result = new AtomicReference<String>();
            var error = new AtomicReference<Throwable>();
            var thread = new Thread(() -> {
                try {
                    result.set(readAll(streamer.reader()));
                } catch (Throwable e) {
                    error.set(e);
                }
                done.countDown();
            });
            thread.start();
            assertFalse(done.await(100, TimeUnit.MILLISECONDS),
                "reader should block until the first feed");
            streamer.feed(charBuffer("Streamed"));
            streamer.feed((ManagedBuffer<?>) null);
            assertTrue(done.await(2, TimeUnit.SECONDS));
            assertNull(error.get());
            assertEquals("Streamed", result.get());
        }

        @Test
        @DisplayName("only the remaining content of a buffer is provided")
        void testRemaining() throws IOException {
            var buf = CharBuffer.allocate(20);
            buf.put("HelloWorld".toCharArray());
            buf.flip();
            buf.position(5);
            var streamer = new InputStreamer();
            streamer.feed(ManagedBuffer.wrap(buf));
            streamer.feed((ManagedBuffer<?>) null);
            assertEquals("World", readAll(streamer.reader()));
        }

        @Test
        @DisplayName("unicode characters are preserved")
        void testUnicode() throws IOException {
            var streamer = new InputStreamer();
            String text = "Hello 世界 🌍 äöü";
            streamer.feed(charBuffer(text));
            streamer.feed((ManagedBuffer<?>) null);
            assertEquals(text, readAll(streamer.reader()));
        }

        @Test
        @DisplayName("concurrent feed and read")
        void testConcurrentFeedAndRead() throws Exception {
            var streamer = new InputStreamer();
            var done = new CountDownLatch(1);
            var result = new AtomicReference<String>();
            var thread = new Thread(() -> {
                try {
                    result.set(readAll(streamer.reader()));
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
                done.countDown();
            });
            thread.start();
            streamer.feed(charBuffer("Hello"));
            Thread.sleep(50);
            streamer.feed(charBuffer(" World!"));
            Thread.sleep(50);
            streamer.feed((ManagedBuffer<?>) null);
            assertTrue(done.await(2, TimeUnit.SECONDS));
            assertEquals("Hello World!", result.get());
        }
    }

    @Nested
    @DisplayName("Binary data as Reader")
    class BinaryAsReader {

        @Test
        @DisplayName("data is decoded using the set charset")
        void testDecode() throws IOException {
            var streamer = new InputStreamer()
                .charset(StandardCharsets.UTF_8);
            streamer.feed(byteBuffer("Hello äöü"));
            streamer.feed((ManagedBuffer<?>) null);
            assertEquals("Hello äöü", readAll(streamer.reader()));
        }

        @Test
        @DisplayName("multi-byte sequences split across buffers "
            + "are decoded")
        void testSplitMultibyteSequence() throws IOException {
            var streamer = new InputStreamer()
                .charset(StandardCharsets.UTF_8);
            // 'a' = 0x61, 'ä' = 0xC3 0xA4, 'b' = 0x62
            streamer.feed(byteBuffer((byte) 0x61, (byte) 0xC3));
            streamer.feed(byteBuffer((byte) 0xA4, (byte) 0x62));
            streamer.feed((ManagedBuffer<?>) null);
            assertEquals("aäb", readAll(streamer.reader()));
        }

        @Test
        @DisplayName("reader blocks until the first feed, then throws "
            + "for binary data without charset")
        void testBlocksThenThrowsWithoutCharset() throws Exception {
            var streamer = new InputStreamer();
            var done = new CountDownLatch(1);
            var error = new AtomicReference<Throwable>();
            var thread = new Thread(() -> {
                try {
                    streamer.reader();
                } catch (Throwable e) {
                    error.set(e);
                }
                done.countDown();
            });
            thread.start();
            assertFalse(done.await(100, TimeUnit.MILLISECONDS),
                "reader should block until the first feed");
            streamer.feed(byteBuffer("Hello"));
            assertTrue(done.await(2, TimeUnit.SECONDS));
            assertInstanceOf(IllegalStateException.class,
                error.get());
        }
    }

    @Nested
    @DisplayName("Text data as InputStream")
    class TextAsInputStream {

        @Test
        @DisplayName("data is encoded using the set charset")
        void testEncode() throws IOException {
            var streamer = new InputStreamer()
                .charset(StandardCharsets.UTF_8);
            streamer.feed(charBuffer("Hello äöü"));
            streamer.feed((ManagedBuffer<?>) null);
            byte[] bytes = streamer.inputStream().readAllBytes();
            assertArrayEquals(
                "Hello äöü".getBytes(StandardCharsets.UTF_8), bytes);
        }

        @Test
        @DisplayName("surrogate pairs split across buffers are encoded")
        @SuppressWarnings("checkstyle:AvoidEscapedUnicodeCharacters")
        void testSplitSurrogatePair() throws IOException {
            var streamer = new InputStreamer()
                .charset(StandardCharsets.UTF_8);
            streamer.feed(charBuffer("a\uD83C"));
            streamer.feed(charBuffer("\uDF0Db"));
            streamer.feed((ManagedBuffer<?>) null);
            assertEquals("a🌍b", readAllBytes(
                streamer.inputStream().readAllBytes()));
        }

        @Test
        @DisplayName("a dangling surrogate at end of feed is replaced")
        @SuppressWarnings("checkstyle:AvoidEscapedUnicodeCharacters")
        void testDanglingSurrogateAtEndOfFeed() throws IOException {
            var streamer = new InputStreamer()
                .charset(StandardCharsets.UTF_8);
            streamer.feed(charBuffer("a\uD83C"));
            streamer.feed((ManagedBuffer<?>) null);
            assertArrayEquals(new byte[] { 0x61, 0x3f },
                streamer.inputStream().readAllBytes());
        }

        @Test
        @DisplayName("inputStream throws for text data without charset")
        void testThrowsWithoutCharset() throws IOException {
            var streamer = new InputStreamer();
            streamer.feed(charBuffer("Hello"));
            var ex = assertThrows(IllegalStateException.class,
                streamer::inputStream);
            assertTrue(ex.getMessage().contains("TEXT"));
        }
    }

    @Nested
    @DisplayName("Type enforcement")
    class TypeEnforcement {

        @Test
        @DisplayName("ByteBuffer then CharBuffer throws")
        void testByteThenCharThrows() throws IOException {
            var streamer = new InputStreamer();
            streamer.feed(byteBuffer("Hello"));
            var ex = assertThrows(IllegalArgumentException.class,
                () -> streamer.feed(charBuffer("World")));
            assertTrue(ex.getMessage().contains("BINARY"));
            assertTrue(ex.getMessage().contains("TEXT"));
            streamer.feed((ManagedBuffer<?>) null);
            assertEquals("Hello", readAllBytes(
                streamer.inputStream().readAllBytes()));
        }

        @Test
        @DisplayName("CharBuffer then ByteBuffer throws")
        void testCharThenByteThrows() throws IOException {
            var streamer = new InputStreamer();
            streamer.feed(charBuffer("Hello"));
            var ex = assertThrows(IllegalArgumentException.class,
                () -> streamer.feed(byteBuffer("World")));
            assertTrue(ex.getMessage().contains("TEXT"));
            assertTrue(ex.getMessage().contains("BINARY"));
            streamer.feed((ManagedBuffer<?>) null);
            assertEquals("Hello", readAll(streamer.reader()));
        }

        @Test
        @DisplayName("a buffer with an unsupported type throws")
        void testUnsupportedType() {
            var streamer = new InputStreamer();
            var buffer = ManagedBuffer.wrap(ShortBuffer.allocate(2));
            assertThrows(IllegalArgumentException.class,
                () -> streamer.feed(buffer));
        }
    }

    @Nested
    @DisplayName("End of feed")
    class EndOfFeed {

        @Test
        @DisplayName("empty feed: inputStream returns an empty stream")
        void testEmptyInputStream() throws IOException {
            var streamer = new InputStreamer();
            streamer.feed((ManagedBuffer<?>) null);
            assertEquals(0,
                streamer.inputStream().readAllBytes().length);
        }

        @Test
        @DisplayName("empty feed: reader returns end of stream")
        void testEmptyReader() throws IOException {
            var streamer = new InputStreamer();
            streamer.feed((ManagedBuffer<?>) null);
            assertEquals(-1, streamer.reader().read());
        }

        @Test
        @DisplayName("feed after end of feed is a no-op")
        void testFeedAfterEndIsNoOp() throws IOException {
            var streamer = new InputStreamer();
            streamer.feed(byteBuffer("Hello"));
            streamer.feed((ManagedBuffer<?>) null);
            streamer.feed(byteBuffer("World"));
            assertEquals("Hello", readAllBytes(
                streamer.inputStream().readAllBytes()));
        }
    }

    @Nested
    @DisplayName("Close")
    class Close {

        @Test
        @DisplayName("close gives the reader end of stream")
        void testCloseEndsStream() throws IOException {
            var streamer = new InputStreamer();
            streamer.feed(byteBuffer("Hello"));
            var in = streamer.inputStream();
            streamer.close();
            assertEquals("Hello", readAllBytes(in.readAllBytes()));
        }

        @Test
        @DisplayName("feed after close is a no-op")
        void testFeedAfterCloseIsNoOp() throws IOException {
            var streamer = new InputStreamer();
            streamer.close();
            streamer.feed(byteBuffer("Hello"));
            assertEquals(0,
                streamer.inputStream().readAllBytes().length);
        }

        @Test
        @DisplayName("inputStream after close without data returns an "
            + "empty stream")
        void testInputStreamAfterCloseWithoutData() throws IOException {
            var streamer = new InputStreamer();
            streamer.close();
            assertEquals(0,
                streamer.inputStream().readAllBytes().length);
        }
    }

    @Nested
    @DisplayName("Charset")
    class CharsetSetting {

        @Test
        @DisplayName("charset cannot be set after the first feed")
        void testCharsetAfterFeedThrows() {
            var streamer = new InputStreamer();
            streamer.feed(byteBuffer("Hello"));
            assertThrows(IllegalStateException.class,
                () -> streamer.charset(StandardCharsets.UTF_8));
        }

        @Test
        @DisplayName("charset can be set before the first feed")
        void testCharsetBeforeFeed() throws IOException {
            var streamer = new InputStreamer()
                .charset(StandardCharsets.UTF_8);
            streamer.feed(byteBuffer("Hello"));
            streamer.feed((ManagedBuffer<?>) null);
            assertEquals("Hello", readAll(streamer.reader()));
        }
    }
}
