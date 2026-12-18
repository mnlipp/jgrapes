/*
 * JGrapes Event Driven Framework
 * Copyright (C) 2016-2026 Michael N. Lipp
 * 
 * This program is free software; you can redistribute it and/or modify it 
 * under the terms of the GNU Affero General Public License as published by 
 * the Free Software Foundation; either version 3 of the License, or 
 * (at your option) any later version.
 * 
 * This program is distributed in the hope that it will be useful, but 
 * WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY
 * or FITNESS FOR A PARTICULAR PURPOSE. See the GNU Affero General Public License 
 * for more details.
 * 
 * You should have received a copy of the GNU Affero General Public License along 
 * with this program; if not, see <http://www.gnu.org/licenses/>.
 */

/**
 * Defines the interfaces and classes that provide
 * the core functionality of the JGrapes event driven component framework.
 * 
 * [TOC formatted]
 * 
 * Components
 * ----------
 * 
 * A JGrapes application consists of a tree of components that interact
 * using events.
 * 
 * ![Sample component tree](ComponentTree.svg)
 *  
 * Components can be defined in two ways. Classes can implement the interface
 * {@link org.jgrapes.core.ComponentType} and provide a special attribute
 * that allows them to access their component manager
 * (see the description of the interface {@link org.jgrapes.core.ComponentType}
 * for details). Alternatively, classes
 * can inherit from {@link org.jgrapes.core.Component}. This base class
 * implements {@link org.jgrapes.core.ComponentType} and also provides the 
 * component manager for the component.
 *  
 * ![Example](Components.svg)
 * 
 * The {@link org.jgrapes.core.Manager} interface enables the components 
 * to access the functions of the framework. This includes methods
 * for manipulating the tree structure 
 * ({@link org.jgrapes.core.Manager#attach(ComponentType)},
 * {@link org.jgrapes.core.Manager#detach()} etc.) and methods
 * for sending and handling events
 * ({@link org.jgrapes.core.Manager#fire(Event, Channel...)},
 * {@link org.jgrapes.core.Manager#addHandler(Method, HandlerScope, int)}).
 * 
 * Events
 * ------
 * 
 * Events are objects that trigger activities of the components that
 * handle them. Because components are usually only interested in certain 
 * kinds of triggers, events implement the {@link org.jgrapes.core.Eligible}
 * interface that enables the user to obtain an event's kind (as criterion)
 * and to filter events according to their kind.
 * 
 * ![Events](Events.svg)
 * 
 * As implemented in the base class {@link org.jgrapes.core.Event}, the 
 * kind of an event is represented by its Java class. E.g. a 
 * {@link org.jgrapes.core.events.Started} event is an instance 
 * of class `org.jgrapes.core.events.Started` and its kind
 * (obtainable from {@link org.jgrapes.core.Event#defaultCriterion()})
 * is `org.jgrapes.core.events.Started.class`.
 * 
 * Especially when building small sample applications, some programmers 
 * prefer to use a name for representing the kind of an event. The core 
 * package supports this by providing the {@link org.jgrapes.core.NamedEvent}.
 * This class overrides {@link org.jgrapes.core.Event#defaultCriterion()}
 * and {@link org.jgrapes.core.Event#isEligibleFor(Object)} so that a
 * simple string is used to represent and match the event's kind.
 *  
 * Event Handlers
 * --------------
 * 
 * Event handlers are methods that are invoked by the framework.
 * These methods have return type `void` and can have zero to
 * two parameters. If specified, the first parameter must be of type
 * {@link org.jgrapes.core.Event} (or, as usual, a subtype of
 * `Event`). The purpose of the second (optional) parameter will be 
 * explained in the next section.
 * 
 * Event handlers are usually registered with the framework using
 * an annotation. The standard annotation for registering event handlers
 * is {@link org.jgrapes.core.annotation.Handler}. See its definition
 * for usage examples. If special needs arise,
 * other annotations for registering handlers may be defined using the 
 * {@link org.jgrapes.core.annotation.HandlerDefinition}.
 * 
 * If the information required for using the handler annotation is not 
 * (completely) available at compile time, handler methods can also be added
 * at runtime using
 * {@link org.jgrapes.core.Manager#addHandler(Method, HandlerScope, int)}.
 * 
 * Channels
 * --------
 * 
 * Because events are usually only relevant for a subset of the application's
 * components, events are fired on so called channels. Event handlers 
 * are attached to one ore more of those channels.
 * 
 * In order for objects to be usable as channels, they must implement the
 * {@link org.jgrapes.core.Channel} interface, which implies implementing
 * the {@link org.jgrapes.core.Eligible} interface. The core package
 * provides two predefined types of channels: the 
 * {@link org.jgrapes.core.ClassChannel}, that uses a Java class for 
 * identification and the {@link org.jgrapes.core.NamedChannel}, that uses 
 * a name (String) for identification. 
 * 
 * A third group of channels is implicitly provided by the
 * {@link org.jgrapes.core.Component}s, which implement the
 * {@link org.jgrapes.core.Channel} interface as well. This means that
 * every component can be used as a channel, with the eligibility defined
 * in such a way that the component's handlers are always invoked 
 * for events that are explicitly "targeted" at the component.
 * 
 * From a conceptional point of view, components fire events on one or 
 * more channels, and the channels forward the events to all (0 to many) 
 * interested event handlers (in reality, channels are only used as
 * identifiers in event management).
 * See {@link org.jgrapes.core.Manager#fire(Event, Channel...)} for
 * a description of how to choose channels when fireing an event.
 *  
 * ![Component-Channel interaction](Component-Channel.svg)
 * 
 * A handler is considered to be interested in an event if it has 
 * registered with one of the channels that the event is fired on
 * and the event is of a type that the handler (annotation) has
 * specified as being processed by the handler (see above)[^handlerCaching].
 * 
 * [^handlerCaching]: The mapping from a tuple "(event, channels)" to the
 * handlers is evaluated once for a new tuple and then cached. So once the
 * cache has been filled, event processing imposes only a relatively
 * small constant overhead over invoking methods directly. The cache is
 * cleared if the handlers are removed or added. Therefore, frequent
 * changes of the applications structure whie running it should be 
 * avoided.
 * 
 * The channels that an event has been fired on are made available
 * when the event is passed to an event handler by 
 * {@link org.jgrapes.core.Event#channels()}. In some use cases, an
 * event handler has to perform an action for each of the channels. To
 * simplify this, an event handler may specify a second parameter
 * of type {@link org.jgrapes.core.Channel}. In this case, the handler
 * is invoked by the framework once for each channel that the event
 * was fired on. If the type of the second parameter is a subtype
 * of {@link org.jgrapes.core.Channel}, it is invoked only if the
 * parameter is assignable from the actual channel.
 * 
 * 
 * Event Pipelines and Processors
 * ------------------------------
 * 
 * The processing of events is organized by so called
 * {@link org.jgrapes.core.EventPipeline event pipelines}.
 * An event pipeline is a queue of events that is processed by a single
 * thread obtained from an {@link java.util.concurrent.ExecutorService}
 * (by default, the {@link Components#defaultExecutorService()}). Events
 * are processed in the order they have been added to the queue.
 * 
 * When an event is fired inside an event handler, it is added to the end
 * of the event pipeline that has invoked the handler (see
 * {@link org.jgrapes.core.Manager#fire(Event, Channel...)}). This ensures
 * that events triggered while handling another event are processed in
 * sequence and that their processing is not interfered with by other
 * threads. Events fired from threads that are not associated with an event
 * pipeline are processed by the component tree's default event pipeline.
 * 
 * ![Event pipeline](EventPipeline.svg)
 * 
 * Before a {@link org.jgrapes.core.events.Start} event has been fired on
 * a component tree, events fired on the tree are buffered. They are
 * processed when the tree is started. A component can create additional
 * event pipelines for events that should be processed independently of
 * the tree's default pipeline (see {@link Manager#newEventPipeline()}
 * and {@link Manager#newEventPipeline(ExecutorService)}). The event
 * pipeline that is used when firing an event from a component's context
 * is returned by {@link Manager#activeEventPipeline()}.
 * 
 * The default implementation of an event pipeline is the
 * {@link org.jgrapes.core.internal.EventProcessor EventProcessor}. It
 * invokes the matching handlers in the order given by their priority
 * (see {@link Manager#addHandler(Method, HandlerScope, int)}). If a
 * handler throws an exception, a
 * {@link org.jgrapes.core.events.HandlingError handling error event} is
 * fired. A handler can also suspend the handling of the event it is
 * invoked for (see {@link Event#suspendHandling()}) and resume it later
 * (see {@link Event#resumeHandling()}). This allows performing
 * asynchronous processing without blocking the pipeline's thread.
 * 
 * See the javadoc of {@link EventPipeline} for details on the functions
 * provided by event pipelines. E.g., {@link EventPipeline#submit(String,
 * Runnable)} can be used to add an action to the pipeline that is
 * executed in sequence with the pipeline's events,
 * {@link EventPipeline#restrictEventSource(EventPipeline)} can be used
 * to ensure that only events from a specific source pipeline are
 * processed by a pipeline, and {@link EventPipeline#awaitExhaustion()}
 * allows waiting until a pipeline has processed all its events.
 * 
 * Logging
 * -------
 * 
 * The package supports some specific (java.util) logging settings.
 * <dl>
 *   <dt>{@code org.jgrapes.core.handlerTracking.level}</dt>
 *   <dd>If set to {@code FINE}, enables events and their handlers to be logged
 *   before the handler is invoked. If set to {@code FINER}, it additionally 
 *   enables events for which no handler is registered to be logged. If set
 *   to {@code FINEST} also logs the result of invoking a handler. This
 *   additional logging is performed at log level {@code FINE}, just as the
 *   logging of the invocations.
 *   
 *   When tracking is enabled, logging still occurs only if the log level
 *   configured for the event's class is at least {@code FINE}. Thus, the
 *   log level of events effectively serves as a filter for handler tracking.
 *   This is reasonable because events themselves are usually passive and
 *   have nothing to contribute to the log when executing their methods.
 *   
 *   Enabling invocation logging incurs some performance overhead because
 *   additional information, which is not required for normal operation,
 *   must be maintained.</dd>
 *   
 *   <dt>{@code org.jgrapes.core.generatorTracking.level}</dt>
 *   <dd>If set to {@code FINE}, the 
 *   event generators added and removed are tracked (usually, they are 
 *   only counted). Differences between the counted and the tracked
 *   generators are reported as errors when
 *   {@link org.jgrapes.core.Components#awaitExhaustion()} is invoked.
 *   In addition, the generators blocking the exhaustion are reported.
 *   If set to {@code FINEST}, addition and removal of generators is
 *   reported as well.
 *   </dd>
 *   
 *   <dt>{@code org.jgrapes.core.classNames.level}</dt>
 *   <dd>If set to {@code FINER}, class names are converted to fully
 *   qualified names in {@code toString()} methods.</dd>
 * </dl>
 *
 * @startuml ComponentTree.svg
 * object Component1 #NavajoWhite
 * object Component2 #NavajoWhite
 * object Component3 #NavajoWhite
 * 
 * Component1 -- Component2
 * Component1 -- Component3
 * 
 * @enduml
 * 
 * @startuml Components.svg
 * 
 * interface Manager {
 *   T attach(T child)
 *   ComponentType detach()
 *   List<ComponentType> children()
 *   ComponentType parent()
 *   ComponentType root()
 *   Channel channel()
 *   Event<T> fire(Event<T> event, Channel[] channels)
 *   void addHandler(Method method, HandlerScope scope, int priority)
 * }
 * interface ComponentType
 * class ComponentWithOwnBaseClass #NavajoWhite {
 *   -<<ComponentManager>> manager: Manager 
 * }
 * class SomeComponent #NavajoWhite
 * 
 * ComponentWithOwnBaseClass *-> "1" Manager
 * Manager <|.. Component
 * ComponentType <|.. Component
 * Component <|-- SomeComponent
 * ComponentType <|.. ComponentWithOwnBaseClass
 * @enduml
 * 
 * @startuml Events.svg
 * 
 * interface Eligible {
 * 	Object defaultCriterion()
 * 	boolean isEligibleFor(Object criterion)
 * }
 * 
 * class Event<T> {
 * 	+Object defaultCriterion()
 * 	+boolean isEligibleFor(Object criterion)
 * }
 * 
 * Event .right.|> Eligible
 * 
 * class NamedEvent {
 * 	-String name
 * 	+NamedEvent(String name)
 * 	+Object defaultCriterion()
 * 	+boolean isEligibleFor(Object criterion)
 * }
 * Event <|-- NamedEvent
 * 
 * class UserEventType #NavajoWhite {
 * 	+Object defaultCriterion()
 * }
 * Event <|-- UserEventType
 * @enduml
 * 
 * @startuml Component-Channel.svg
 * 
 * class Component {
 *  + fire(event: Event): void
 *  + onSomeEvent(): void
 * }
 * 
 * class SomeChannel {
 *  + forward(event: Event): void
 * }
 * 
 * Component -[hidden]right-> SomeChannel
 * 
 * Component ..> "0..*" SomeChannel : <<call>>
 * note right on link: fire event
 * 
 * Component "0..*" <.. SomeChannel : <<call>>
 * note left on link
 * invoke event 
 * handlers
 * end note
 * 
 * @enduml
 * 
 * @startuml EventPipeline.svg
 * allowmixing
 * 
 * class Component1 #NavajoWhite {
 *   + fire(event: Event): void
 * }
 * 
 * class Component2 #NavajoWhite {
 *   + onSomeEvent(event: Event): void
 * }
 * 
 * queue "Event pipeline" as PipelineQueue
 * 
 * Component1 -[hidden]right- PipelineQueue
 * 
 * Component1 ..> PipelineQueue : <<call>>
 * note right on link
 * add event to end
 * of queue
 * end note
 * 
 * PipelineQueue ..> Component2 : <<call>>
 * note left on link
 * invoke handlers
 * end note
 * 
 * Component2 ..> PipelineQueue : <<call>>
 * note right on link
 * add event to end
 * of queue
 * end note
 * 
 * @enduml
 * 
 * @startuml package-hierarchy.svg
 * skinparam svgLinkTarget _parent
 * 
 * package org.jgrapes {
 *     package org.jgrapes.core [[../core/package-summary.html]] {
 *     }
 * 
 *     package org.jgrapes.util [[../util/package-summary.html]] {
 *     }
 * 
 *     package org.jgrapes.io [[../io/package-summary.html]] {
 *     }
 * 
 *     package org.jgrapes.http [[../http/package-summary.html]] {
 *     }
 *     
 *     package org.jgrapes.mail [[../mail/package-summary.html]] {
 *     }
 * }
 * 
 * org.jgrapes.core <.right. org.jgrapes.util
 * org.jgrapes.core <.. org.jgrapes.io
 * org.jgrapes.util <.. org.jgrapes.io
 * org.jgrapes.io <.right. org.jgrapes.http
 * org.jgrapes.io <.up. org.jgrapes.mail
 * 
 * @enduml
 */
package org.jgrapes.core;
