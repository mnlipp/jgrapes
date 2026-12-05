/*
 * JGrapes UPnP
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

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import org.jgrapes.io.util.InputCollector;
import org.jgrapes.io.util.InputCollector.CollectedType;
import org.jgrapes.io.util.ManagedBuffer;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

@DisplayName("InputCollector Tests")
class InputCollectorTests {

    private InputCollector collector;

    @BeforeEach
    void setUp() {
        collector = new InputCollector();
    }

    private static ManagedBuffer<ByteBuffer> byteBuffer(byte... data) {
        var buf = ByteBuffer.wrap(data);
        return ManagedBuffer.wrap(buf);
    }

    private static ManagedBuffer<ByteBuffer> byteBuffer(String text) {
        return byteBuffer(text.getBytes(StandardCharsets.UTF_8));
    }

    private static ManagedBuffer<CharBuffer> charBuffer(CharSequence text) {
        var buf = CharBuffer.wrap(text);
        return ManagedBuffer.wrap(buf);
    }

    @Nested
    @DisplayName("Initial state")
    class InitialState {

        @Test
        @DisplayName("collectedType is UNDEFINED before any feed")
        void testTypeUnset() {
            assertEquals(CollectedType.UNDEFINED,
                collector.collectedType());
        }

        @Test
        @DisplayName("collectedBytes throws when no data fed")
        void testBytesBeforeFeed() {
            var ex = assertThrows(IllegalStateException.class,
                () -> collector.collectedBytes());
            assertTrue(ex.getMessage().contains("UNDEFINED"));
        }

        @Test
        @DisplayName("collectedText throws when no data fed")
        void testTextBeforeFeed() {
            var ex = assertThrows(IllegalStateException.class,
                () -> collector.collectedText());
            assertTrue(ex.getMessage().contains("UNDEFINED"));
        }
    }

    @Nested
    @DisplayName("Binary collection")
    class BinaryCollection {

        @Test
        @DisplayName("single ByteBuffer feed")
        void testSingleFeed() {
            collector.feed(byteBuffer("Hello"));
            assertEquals(CollectedType.BINARY, collector.collectedType());
            assertArrayEquals("Hello".getBytes(StandardCharsets.UTF_8),
                collector.collectedBytes());
        }

        @Test
        @DisplayName("multiple ByteBuffer feeds accumulate")
        void testMultipleFeeds() {
            collector.feed(byteBuffer("Hello"));
            collector.feed(byteBuffer(" "));
            collector.feed(byteBuffer("World"));
            assertEquals(CollectedType.BINARY, collector.collectedType());
            assertArrayEquals("Hello World"
                .getBytes(StandardCharsets.UTF_8),
                collector.collectedBytes());
        }

        @Test
        @DisplayName("empty ByteBuffer feed is accepted")
        void testEmptyFeed() {
            collector.feed(byteBuffer(new byte[0]));
            assertEquals(CollectedType.BINARY, collector.collectedType());
            assertArrayEquals(new byte[0], collector.collectedBytes());
        }

        @Test
        @DisplayName("collectedText throws for binary-collected data")
        void testTextOnBinary() {
            collector.feed(byteBuffer("Hello"));
            var ex = assertThrows(IllegalStateException.class,
                () -> collector.collectedText());
            assertTrue(ex.getMessage().contains("BINARY"));
        }

        @Test
        @DisplayName("UTF-8 multi-byte characters are preserved")
        void testMultiByteCharacters() {
            String text = "Hello äöü ÄÖÜ";
            collector.feed(byteBuffer(text));
            assertArrayEquals(text.getBytes(StandardCharsets.UTF_8),
                collector.collectedBytes());
        }

        @Test
        @DisplayName("binary data with null bytes is preserved")
        void testNullBytes() {
            byte[] data = { 0x48, 0x65, 0x00, 0x6c, 0x6c, 0x6f };
            collector.feed(byteBuffer(data));
            assertArrayEquals(data, collector.collectedBytes());
        }

        @Test
        @DisplayName("collectedBytes returns independent copy")
        void testIndependentCopy() {
            collector.feed(byteBuffer("Hello"));
            byte[] first = collector.collectedBytes();
            byte[] second = collector.collectedBytes();
            assertNotSame(first, second);
            assertArrayEquals(first, second);
        }
    }

    @Nested
    @DisplayName("Text collection")
    class TextCollection {

        @Test
        @DisplayName("single CharBuffer feed")
        void testSingleFeed() {
            collector.feed(charBuffer("Hello"));
            assertEquals(CollectedType.TEXT, collector.collectedType());
            assertEquals("Hello", collector.collectedText());
        }

        @Test
        @DisplayName("multiple CharBuffer feeds accumulate")
        void testMultipleFeeds() {
            collector.feed(charBuffer("Hello"));
            collector.feed(charBuffer(" "));
            collector.feed(charBuffer("World"));
            assertEquals(CollectedType.TEXT, collector.collectedType());
            assertEquals("Hello World", collector.collectedText());
        }

        @Test
        @DisplayName("empty CharBuffer feed is accepted")
        void testEmptyFeed() {
            collector.feed(charBuffer(""));
            assertEquals(CollectedType.TEXT, collector.collectedType());
            assertEquals("", collector.collectedText());
        }

        @Test
        @DisplayName("collectedBytes throws for text-collected data")
        void testBytesOnText() {
            collector.feed(charBuffer("Hello"));
            var ex = assertThrows(IllegalStateException.class,
                () -> collector.collectedBytes());
            assertTrue(ex.getMessage().contains("TEXT"));
        }

        @Test
        @DisplayName("Unicode characters are preserved")
        void testUnicodeCharacters() {
            String text = "Hello 世界 🌍";
            collector.feed(charBuffer(text));
            assertEquals(text, collector.collectedText());
        }

        @Test
        @DisplayName("newline and special characters are preserved")
        void testSpecialCharacters() {
            String text = "Line1\nLine2\tTab\r\nWindows";
            collector.feed(charBuffer(text));
            assertEquals(text, collector.collectedText());
        }
    }

    @Nested
    @DisplayName("Type enforcement")
    class TypeEnforcement {

        @Test
        @DisplayName("ByteBuffer then CharBuffer throws")
        void testByteThenCharThrows() {
            collector.feed(byteBuffer("Hello"));
            assertEquals(CollectedType.BINARY, collector.collectedType());

            var ex = assertThrows(IllegalArgumentException.class,
                () -> collector.feed(charBuffer("World")));
            assertTrue(ex.getMessage().contains("BINARY"));
            assertTrue(ex.getMessage().contains("TEXT"));
        }

        @Test
        @DisplayName("CharBuffer then ByteBuffer throws")
        void testCharThenByteThrows() {
            collector.feed(charBuffer("Hello"));
            assertEquals(CollectedType.TEXT, collector.collectedType());

            var ex = assertThrows(IllegalArgumentException.class,
                () -> collector.feed(byteBuffer("World")));
            assertTrue(ex.getMessage().contains("TEXT"));
            assertTrue(ex.getMessage().contains("BINARY"));
        }

        @Test
        @DisplayName("data before type change is still accessible")
        void testDataPreservedAfterFailedChange() {
            collector.feed(byteBuffer("Hello"));
            assertThrows(IllegalArgumentException.class,
                () -> collector.feed(charBuffer("World")));
            assertArrayEquals("Hello".getBytes(StandardCharsets.UTF_8),
                collector.collectedBytes());
        }

        @Test
        @DisplayName("same type is always accepted")
        void testSameTypeAccepted() {
            collector.feed(byteBuffer("A"));
            collector.feed(byteBuffer("B"));
            collector.feed(byteBuffer("C"));
            assertArrayEquals("ABC".getBytes(StandardCharsets.UTF_8),
                collector.collectedBytes());
        }
    }

    @Nested
    @DisplayName("Null handling")
    class NullHandling {

        @Test
        @DisplayName("null feed before any data is accepted")
        void testNullBeforeFeed() {
            collector.feed((ManagedBuffer<ByteBuffer>) null);
            assertEquals(CollectedType.UNDEFINED,
                collector.collectedType());
        }

        @Test
        @DisplayName("null feed after binary data is accepted")
        void testNullAfterBinary() {
            collector.feed(byteBuffer("Hello"));
            collector.feed((ManagedBuffer<ByteBuffer>) null);
            assertEquals(CollectedType.BINARY, collector.collectedType());
            assertArrayEquals("Hello".getBytes(StandardCharsets.UTF_8),
                collector.collectedBytes());
        }

        @Test
        @DisplayName("null feed after text data is accepted")
        void testNullAfterText() {
            collector.feed(charBuffer("Hello"));
            collector.feed((ManagedBuffer<CharBuffer>) null);
            assertEquals(CollectedType.TEXT, collector.collectedType());
            assertEquals("Hello", collector.collectedText());
        }

        @Test
        @DisplayName("multiple null feeds are accepted")
        void testMultipleNulls() {
            collector.feed((ManagedBuffer<ByteBuffer>) null);
            collector.feed((ManagedBuffer<ByteBuffer>) null);
            assertEquals(CollectedType.UNDEFINED,
                collector.collectedType());
        }

        @Test
        @DisplayName("null between feeds does not change type")
        void testNullBetweenFeeds() {
            collector.feed(byteBuffer("A"));
            collector.feed((ManagedBuffer<ByteBuffer>) null);
            collector.feed(byteBuffer("B"));
            assertArrayEquals("AB".getBytes(StandardCharsets.UTF_8),
                collector.collectedBytes());
        }
    }

    @Nested
    @DisplayName("Buffer position handling")
    class BufferPositionHandling {

        @Test
        @DisplayName("only remaining bytes are collected")
        void testRemainingBytes() {
            var buf = ByteBuffer.allocate(10);
            buf.put("HelloWorld".getBytes(StandardCharsets.UTF_8));
            buf.position(5);
            collector.feed(ManagedBuffer.wrap(buf));
            assertArrayEquals("World".getBytes(StandardCharsets.UTF_8),
                collector.collectedBytes());
        }

        @Test
        @DisplayName("only remaining chars are collected")
        void testRemainingChars() {
            var buf = CharBuffer.allocate(20);
            buf.put("HelloWorld".toCharArray());
            buf.flip();
            buf.position(5);
            collector.feed(ManagedBuffer.wrap(buf));
            assertEquals("World", collector.collectedText());
        }
    }

    @Nested
    @DisplayName("Large data")
    class LargeData {

        @Test
        @DisplayName("large binary data is collected correctly")
        void testLargeBinary() {
            byte[] data = new byte[1024 * 1024];
            for (int i = 0; i < data.length; i++) {
                data[i] = (byte) (i % 256);
            }
            collector.feed(byteBuffer(data));
            assertArrayEquals(data, collector.collectedBytes());
        }

        @Test
        @DisplayName("large text data is collected correctly")
        void testLargeText() {
            StringBuilder builder = new StringBuilder();
            for (int i = 0; i < 10000; i++) {
                builder.append("Line ").append(i).append('\n');
            }
            String expected = builder.toString();
            collector.feed(charBuffer(expected));
            assertEquals(expected, collector.collectedText());
        }

        @Test
        @DisplayName("many small feeds accumulate correctly")
        void testManySmallFeeds() {
            for (int i = 0; i < 1000; i++) {
                collector.feed(byteBuffer(String.valueOf(i % 10)));
            }
            StringBuilder expected = new StringBuilder();
            for (int i = 0; i < 1000; i++) {
                expected.append(i % 10);
            }
            assertArrayEquals(expected.toString()
                .getBytes(StandardCharsets.UTF_8),
                collector.collectedBytes());
        }
    }
}
