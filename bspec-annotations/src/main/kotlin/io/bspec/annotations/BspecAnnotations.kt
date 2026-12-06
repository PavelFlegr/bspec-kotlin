package io.bspec.annotations

@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
annotation class BspecSubsystem(val name: String, val layer: String = "base")

@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
annotation class BspecGroups(vararg val names: String)

@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
annotation class Resource(
    val states: Array<String> = [],
    val initial: String = "",
    val compositeUnique: Array<String> = [],
)

@Target(AnnotationTarget.PROPERTY, AnnotationTarget.VALUE_PARAMETER, AnnotationTarget.FIELD)
@Retention(AnnotationRetention.RUNTIME)
annotation class Pii

@Target(AnnotationTarget.PROPERTY, AnnotationTarget.VALUE_PARAMETER, AnnotationTarget.FIELD)
@Retention(AnnotationRetention.RUNTIME)
annotation class Index

@Target(AnnotationTarget.PROPERTY, AnnotationTarget.VALUE_PARAMETER, AnnotationTarget.FIELD)
@Retention(AnnotationRetention.RUNTIME)
annotation class Unique

@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
@Repeatable
annotation class Relation(val name: String, val left: String, val right: String)

@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
@Repeatable
annotation class Invariant(val name: String, val expr: String)

@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
@Repeatable
annotation class Policy(val resource: String, val rules: Array<String>)

@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
annotation class System(val name: String, val groups: Array<String> = [])

@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.RUNTIME)
annotation class ExternalSystem(val name: String, val groups: Array<String> = ["InternalSystem"])

@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class Action(
    val http: String = "",
    val idempotentBy: String = "",
    val timeout: String = "",
    val bestEffort: Boolean = false,
    val faults: Array<String> = [],
)

@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class Permission(val expr: String, val name: String = "")

@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class HelperFn

@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class Event(
    val name: String = "",
    val idempotent: Boolean = true,
    val onState: String = "",
    val allStates: Array<String> = [],
)

/** Optional base class for @Resource entities so `entity.state` is strongly typed in Kotlin. */
open class BspecResource(var state: String = "")

/** Runtime DSL stubs recognized directly by the bspec Kotlin IR compiler plugin. */
object BspecDsl {
    class LockSet
    class CallErrorScope {
        fun on(category: String, block: () -> Unit) {}
    }

    fun locks(vararg targets: Any): LockSet = LockSet()
    inline fun tx(label: String, locks: LockSet = LockSet(), block: () -> Unit) { block() }
    fun assume(condition: Boolean) { require(condition) }
    fun <T : Any> create(vararg fields: Pair<String, Any?>): T {
        throw UnsupportedOperationException("Compiled/modeled by bspec")
    }
    fun spawn(eventName: String, vararg args: Any?) {}
    inline fun <T> call(
        retries: Int = 0,
        noinline onError: (CallErrorScope.() -> Unit)? = null,
        block: () -> T,
    ): T = block()
    inline fun <T> tryCall(block: () -> T): T = block()
    fun <T : Any> queryList(vararg filters: Pair<String, Any?>): List<T> = emptyList()
}
