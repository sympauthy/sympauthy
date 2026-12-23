package com.sympauthy.api.flow.step

import com.sympauthy.api.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.api.flow.InteractiveFlowRoute
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.compiledClassesOf
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.HttpMethodMapping
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.Handle
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type
import java.lang.reflect.Method

/**
 * Holds every route of a flow step's controller to resolving its session through
 * [InteractiveAuthFlowSessionControllerUtil] gated on the step the session stands on, and on the step's own
 * [InteractiveFlowRoute]: the one named as the step's package is.
 *
 * A call to the util that is not handed a session already resolved is one resolving it, and has to name a route.
 * The calls are read off the compiled controller, following those into its own methods and into the lambdas it
 * hands the util, which compile into classes of their own.
 */
class StepGateTest {

    private val util = Type.getInternalName(InteractiveAuthFlowSessionControllerUtil::class.java)

    private val route = Type.getInternalName(InteractiveFlowRoute::class.java)

    private val resolvedSession = Type.getDescriptor(OnGoingInteractiveFlowSession::class.java)

    private val controllers: List<Class<*>> by lazy {
        compiledClassesOf(StepGateTest::class.java.packageName)
            .filter { it.isAnnotationPresent(Controller::class.java) }
    }

    @Test
    fun `Every route of a step resolves its session through a fetch gated on its own route`() {
        assertTrue(controllers.isNotEmpty(), "no step declares a controller, so this test reads nothing")

        val ungated = controllers.flatMap { controller ->
            val ownRoute = InteractiveFlowRoute.entries.firstOrNull {
                it.name.replace("_", "").lowercase() == controller.packageName.substringAfterLast('.')
            } ?: return@flatMap listOf("${controller.name} is in the package of no route")
            val reader = Bytecode(controller.classLoader)
            controller.declaredMethods.filter(::isRoute).mapNotNull { method ->
                val name = "${controller.simpleName}.${method.name}"
                val reached = reader.reachedFrom(Type.getInternalName(controller), method.key)
                val resolving = reached.filterIsInstance<Call>()
                    .filter { it.owner == util && resolvedSession !in it.descriptor }
                val unguarded = resolving.filterNot { "L$route;" in it.descriptor }.map { it.name }.distinct()
                val otherRoutes = reached.filterIsInstance<RouteRead>().map { it.route }.toSet() - ownRoute.name
                when {
                    resolving.isEmpty() -> "$name resolves no session through the util"
                    unguarded.isNotEmpty() -> "$name calls $unguarded"
                    otherRoutes.isNotEmpty() -> "$name names $otherRoutes"
                    else -> null
                }
            }
        }
        assertEquals(emptyList<String>(), ungated)
    }

    private fun isRoute(method: Method) = method.annotations
        .any { it.annotationClass.java.isAnnotationPresent(HttpMethodMapping::class.java) }

    private val Method.key get() = name + Type.getMethodDescriptor(this)

    /** What a method does that this test reads. */
    private sealed interface Read

    private data class Call(val owner: String, val name: String, val descriptor: String) : Read

    private data class RouteRead(val route: String) : Read

    /** A method of [owner] reached from another, [key] being its name and descriptor, or every method of it. */
    private data class Reached(val owner: String, val key: String?)

    /** The compiled classes [loader] holds, read for what their methods do. */
    private inner class Bytecode(private val loader: ClassLoader) {

        /** What each method of a class reads and reaches, keyed by the internal name of the class. */
        private val classes = mutableMapOf<String, Map<String, Pair<List<Read>, List<Reached>>>>()

        /**
         * What the method [key] of [owner] reads, and what every method it reaches reads: a method of the class
         * that declares it, a lambda it creates, or a class nested in that class it instantiates.
         */
        fun reachedFrom(owner: String, key: String): Set<Read> {
            val reads = mutableSetOf<Read>()
            val visited = mutableSetOf<Reached>()
            val pending = ArrayDeque(listOf(Reached(owner, key)))
            while (pending.isNotEmpty()) {
                val next = pending.removeFirst()
                if (!visited.add(next)) continue
                val methods = methodsOf(next.owner)
                val selected = if (next.key == null) methods.values else listOfNotNull(methods[next.key])
                selected.forEach { (read, reached) ->
                    reads += read
                    pending += reached.filter { it.owner == owner || it.owner.startsWith("$owner$") }
                }
            }
            return reads
        }

        private fun methodsOf(owner: String) = classes.getOrPut(owner) {
            val methods = mutableMapOf<String, Pair<MutableList<Read>, MutableList<Reached>>>()
            val bytes = loader.getResourceAsStream("$owner.class")!!.use { it.readBytes() }
            ClassReader(bytes).accept(
                object : ClassVisitor(Opcodes.ASM9) {
                    override fun visitMethod(
                        access: Int,
                        name: String,
                        descriptor: String,
                        signature: String?,
                        exceptions: Array<out String>?
                    ): MethodVisitor {
                        val (read, reached) = methods.getOrPut(name + descriptor) {
                            mutableListOf<Read>() to mutableListOf()
                        }
                        return MethodReader(read, reached)
                    }
                },
                ClassReader.SKIP_DEBUG
            )
            methods
        }
    }

    private inner class MethodReader(
        private val read: MutableList<Read>,
        private val reached: MutableList<Reached>
    ) : MethodVisitor(Opcodes.ASM9) {

        override fun visitMethodInsn(
            opcode: Int,
            owner: String,
            name: String,
            descriptor: String,
            isInterface: Boolean
        ) {
            read += Call(owner, name, descriptor)
            reached += Reached(owner, name + descriptor)
        }

        override fun visitFieldInsn(opcode: Int, owner: String, name: String, descriptor: String) {
            if (opcode == Opcodes.GETSTATIC && owner == route) read += RouteRead(name)
        }

        override fun visitTypeInsn(opcode: Int, type: String) {
            if (opcode == Opcodes.NEW) reached += Reached(type, null)
        }

        override fun visitInvokeDynamicInsn(
            name: String,
            descriptor: String,
            bootstrapMethodHandle: Handle,
            vararg bootstrapMethodArguments: Any
        ) {
            bootstrapMethodArguments.filterIsInstance<Handle>()
                .forEach { reached += Reached(it.owner, it.name + it.desc) }
        }
    }
}
