---
layout: default
title: JGrapes Patterns
tocTitle: Patterns
---

This page collects recurring patterns for building applications with the
JGrapes framework. It complements the architectural description in the
[org.jgrapes.core package description][core-pkg], which introduces the core
concepts: components, events, event handlers, channels, and event pipelines.

## Processing events on a dedicated event pipeline

### The problem

A component normally handles events on the tree's *default event pipeline*.
All events fired in the application are queued on this single pipeline and
processed in the order they arrive. This works well for the control flow of an
application. But some components receive a high volume of events from an
external source: the messages of a network protocol, the frames of an I/O
stream, or the updates of a connected device.

Handling these events on the default event pipeline has two drawbacks:

* They are interleaved with all other events. A slow handler of an unrelated
  event delays the processing of the incoming events, and the incoming events
  can starve the handlers of all other events.
* The component cannot rely on the relative order of its own events if other
  components interleave their events.

### The approach

Create a *dedicated event pipeline* for the component's incoming events. Events
added to this pipeline are processed by a single thread (obtained from the
executor service) and in the order they are added, independently of the default
event pipeline.

If the processing of an incoming event produces a *result event* that must be
visible to the rest of the application, fire the result on the tree's default
event pipeline. This *re-synchronizes* the result with the rest of the
application.

### Step by step

The example shows a component that receives frames from an external source,
processes them, and fires a `FrameProcessed` event for each frame.

**1. Create a dedicated event pipeline.**

```java
private final EventPipeline frames = newEventPipeline();
```

[`newEventPipeline()`][manager] creates a new event pipeline that processes its
events with a single thread from the executor service (by default, the one
returned by `Components.defaultExecutorService()`). The pipeline is independent
of the tree's default event pipeline.

**2. Fire the incoming events on the dedicated pipeline, addressed to the
component.**

```java
// from the thread that receives the frames
frames.fire(new FrameArrived(payload), this);
```

Firing with `this` as the channel addresses the event to the component. The
event is queued on the dedicated pipeline.

**3. Handle the events with a handler scoped to the component.**

```java
@Handler(channels = Self.class)
public void onFrameArrived(FrameArrived event) {
    var value = process(event.payload());
    if (value != null) {
        startPipeline.fire(new FrameProcessed(value), channel());
    }
}
```

The `channels = Self.class` scope ensures that the handler is invoked only for
events fired on the component itself, not for events on other channels. Since
the event was queued on the dedicated pipeline, the handler runs on that
pipeline's thread.

**4. Capture the tree's default event pipeline.**

```java
private volatile EventPipeline startPipeline;

@Handler
public void onStart(Start event) {
    startPipeline = event.processedBy()
        .orElseGet(this::activeEventPipeline);
    // ... start receiving frames ...
}
```

[`event.processedBy()`][event] returns the event pipeline that is processing the
event. The `Start` event is processed by the tree's default event pipeline, so
this captures the default pipeline. The `orElseGet` fallback covers the case
where the component is started without a `Start` event from the pipeline (a
unit test that calls `onStart` directly, for example).

**5. Fire the result events on the default event pipeline.**

```java
startPipeline.fire(new FrameProcessed(value), channel());
```

This queues the result event on the default event pipeline, so it is processed
like any other event fired in the application.

### Why the result must be fired explicitly

Inside an event handler, [`Manager.fire(Event)`][manager] adds the event to the
event pipeline that has invoked the handler. So if you called `fire(result)`
from `onFrameArrived`, the result would be processed by the *same* (dedicated)
pipeline &mdash; it would not be re-synchronized with the rest of the
application.

To re-synchronize, you must fire the result on the default event pipeline
explicitly, using the pipeline captured in step 4. The explicit `channel()`
argument fires the event on the component's channel, the same channel that
`Manager.fire(Event)` would use. Without it, the pipeline fires the event on
the broadcast channel.

### Concurrency

The component now has state that is accessed from two different event pipelines:
the dedicated pipeline (processing the incoming events) and the default pipeline
(handling the component's lifecycle events). Any state shared between the two
must be thread-safe:

* Use concurrent collections (e.g. `ConcurrentHashMap`) for maps that are
  written by one pipeline and read by the other.
* Publish references that are written by one pipeline and read by the other with
  `volatile`, or another safe publication mechanism.

### Usage within JGrapes

The JGrapes I/O components use this pattern extensively.
[`SocketConnector`][socket-connector] and [`SocketServer`][socket-server]
(both extending [`SocketConnectionManager`][socket-connection-manager]) manage
socket connections, and each connection is handled by a `SocketChannelImpl`
subchannel that creates its own dedicated pipelines:

* The connection's input and close events (`Input`, `Closed`) are fired on a
  dedicated pipeline with the connection as the channel, so each connection is
  processed on its own thread &mdash; isolated from the tree's default event
  pipeline and from the other connections.
* The response pipeline, used for events going back to the connection's
  initiator, is a dedicated pipeline as well, so the response events are
  written in the proper sequence.
* `setExecutorService(...)` controls the executor service these pipelines use,
  which allows limiting the maximum load from the network.

### Summary

| Step    | API                                    | Purpose                          |
|---------|----------------------------------------|----------------------------------|
| Create  | `newEventPipeline()`                   | dedicated pipeline, own thread   |
| Fire in | `pipeline.fire(event, this)`           | queue on the dedicated pipeline |
| Handle  | `@Handler(channels = Self.class)`      | run on the dedicated pipeline   |
| Capture | `event.processedBy()`                  | the default event pipeline      |
| Fire out| `startPipeline.fire(result, channel())`| re-synchronize                  |

[core-pkg]: latest-release/javadoc/org/jgrapes/core/package-summary.html
[manager]: latest-release/javadoc/org/jgrapes/core/Manager.html
[event]: latest-release/javadoc/org/jgrapes/core/Event.html
[socket-connector]: latest-release/javadoc/org/jgrapes/net/SocketConnector.html
[socket-server]: latest-release/javadoc/org/jgrapes/net/SocketServer.html
[socket-connection-manager]: latest-release/javadoc/org/jgrapes/net/SocketConnectionManager.html