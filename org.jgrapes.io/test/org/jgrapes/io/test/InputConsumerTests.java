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

import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.jgrapes.io.events.Input;
import org.jgrapes.io.util.InputConsumer;
import org.jgrapes.io.util.LineCollector;
import org.jgrapes.io.util.ManagedBuffer;
import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

@DisplayName("InputConsumer Tests")
class InputConsumerTests {

    /**
     * Records all invocations of {@link #feed(ManagedBuffer)} to allow
     * asserting on the calls the default {@code feed(Input)} method
     * performs.
     */
    static class RecordingConsumer implements InputConsumer {

        final List<ManagedBuffer<?>> fed = new ArrayList<>();

        @Override
        public <W extends Buffer> void feed(ManagedBuffer<W> buffer) {
            fed.add(buffer);
        }
    }

    private RecordingConsumer consumer;

    @BeforeEach
    void setUp() {
        consumer = new RecordingConsumer();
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
    @DisplayName("feed(Input) with null event")
    class NullEvent {

        @Test
        @DisplayName("null event ends the feed")
        void testNullEvent() {
            consumer.feed((Input<ByteBuffer>) null);
            assertEquals(1, consumer.fed.size());
            assertNull(consumer.fed.get(0));
        }
    }

    @Nested
    @DisplayName("feed(Input) with event")
    class Event {

        @Test
        @DisplayName("event without end of record feeds buffer only")
        void testEventWithoutEor() {
            var buffer = byteBuffer("Hello");
            consumer.feed(Input.fromSource(buffer, false));
            assertEquals(1, consumer.fed.size());
            assertSame(buffer, consumer.fed.get(0));
        }

        @Test
        @DisplayName("event with end of record feeds buffer and null")
        void testEventWithEor() {
            var buffer = byteBuffer("Hello");
            consumer.feed(Input.fromSource(buffer, true));
            assertEquals(2, consumer.fed.size());
            assertSame(buffer, consumer.fed.get(0));
            assertNull(consumer.fed.get(1));
        }

        @Test
        @DisplayName("event with end of record feeds buffer before null")
        void testOrderOfFeedCalls() {
            var buffer = charBuffer("Hello");
            consumer.feed(Input.fromSource(buffer, true));
            assertSame(buffer, consumer.fed.get(0));
            assertNull(consumer.fed.get(1));
        }

        @Test
        @DisplayName("multiple events are fed in sequence")
        void testMultipleEvents() {
            var buffer1 = byteBuffer("Hello");
            var buffer2 = byteBuffer("World");
            consumer.feed(Input.fromSource(buffer1, false));
            consumer.feed(Input.fromSource(buffer2, true));
            assertEquals(3, consumer.fed.size());
            assertSame(buffer1, consumer.fed.get(0));
            assertSame(buffer2, consumer.fed.get(1));
            assertNull(consumer.fed.get(2));
        }
    }

    @Nested
    @DisplayName("feed(Input) with LineCollector")
    class WithLineCollector {

        @Test
        @DisplayName("event without end of record does not end the feed")
        void testNoEorDoesNotEndFeed() {
            var collector = new LineCollector();
            collector.feed(Input.fromSource(charBuffer("Line1\n"), false));
            assertFalse(collector.eof());
            assertEquals("Line1", collector.getLine());
        }

        @Test
        @DisplayName("event with end of record ends the feed")
        void testEorEndsFeed() {
            var collector = new LineCollector();
            collector.feed(Input.fromSource(charBuffer("Line1\n"), false));
            assertFalse(collector.eof());
            collector.feed(Input.fromSource(charBuffer("Line2"), true));
            assertTrue(collector.eof());
            assertEquals("Line1", collector.getLine());
            assertEquals("Line2", collector.getLine());
        }

        @Test
        @DisplayName("null event ends the feed")
        void testNullEventEndsFeed() {
            var collector = new LineCollector();
            collector.feed(Input.fromSource(charBuffer("Line1"), false));
            assertFalse(collector.eof());
            collector.feed((Input<CharBuffer>) null);
            assertTrue(collector.eof());
            assertEquals("Line1", collector.getLine());
        }
    }
}
