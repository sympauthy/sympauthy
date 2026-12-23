package com.sympauthy.api.flow.step

import com.sympauthy.api.InteractiveAuthFlowSessionControllerUtil
import com.sympauthy.api.flow.InteractiveFlowRoute
import com.sympauthy.compiledClassesOf
import io.micronaut.http.annotation.Controller
import io.micronaut.http.annotation.HttpMethodMapping
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type

/**
 * Holds every route of a flow step's controller to resolving its session through a fetch of
 * [InteractiveAuthFlowSessionControllerUtil] gated on the step the session stands on: one naming an
 * [InteractiveFlowRoute]. It reads the calls each route makes, and the calls of the methods of its own controller
 * it makes them through, off the compiled controller.
 */
class StepGateTest {

    private val util = Type.getInternalName(InteractiveAuthFlowSessionControllerUtil::class.java)

    private val route = Type.getDescriptor(InteractiveFlowRoute::class.java)

    private val controllers: List<Class<*>> by lazy {
        compiledClassesOf(StepGateTest::class.java.packageName)
            .filter { it.isAnnotationPresent(Controller::class.java) }
    }

    @Test
    fun `Every route of a step resolves its session through a fetch gated on its step`() {
        assertTrue(controllers.isNotEmpty(), "no step declares a controller, so this test reads nothing")

        val ungated = controllers.flatMap { controller ->
            val calls = callsOf(controller)
            controller.declaredMethods.filter(::isRoute).mapNotNull { method ->
                val fetches = reachedFrom(Type.getInternalName(controller), method.key, calls)
                    .filter { it.owner == util && it.name.startsWith("fetch") }
                val unguarded = fetches.filterNot { route in it.descriptor }.map { it.name }.distinct()
                when {
                    fetches.isEmpty() -> "${controller.simpleName}.${method.name} resolves no session through the util"
                    unguarded.isNotEmpty() -> "${controller.simpleName}.${method.name} calls $unguarded"
                    else -> null
                }
            }
        }
        assertEquals(emptyList<String>(), ungated)
    }

    private fun isRoute(method: java.lang.reflect.Method) = method.annotations
        .any { it.annotationClass.java.isAnnotationPresent(HttpMethodMapping::class.java) }

    private val java.lang.reflect.Method.key get() = name + Type.getMethodDescriptor(this)

    /** The calls [from] makes, and the calls of every method of [owner] it reaches through them. */
    private fun reachedFrom(owner: String, from: String, calls: Map<String, List<Call>>): Set<Call> {
        val reached = mutableSetOf<Call>()
        val visited = mutableSetOf<String>()
        val pending = ArrayDeque(listOf(from))
        while (pending.isNotEmpty()) {
            val method = pending.removeFirst()
            if (!visited.add(method)) continue
            calls[method].orEmpty().forEach { call ->
                reached += call
                if (call.owner == owner) pending += call.name + call.descriptor
            }
        }
        return reached
    }

    /** The calls each method of [controller] makes, keyed by the name and descriptor of the method. */
    private fun callsOf(controller: Class<*>): Map<String, List<Call>> {
        val calls = mutableMapOf<String, MutableList<Call>>()
        val bytes = controller.getResourceAsStream("${controller.simpleName}.class")!!.use { it.readBytes() }
        ClassReader(bytes).accept(
            object : ClassVisitor(Opcodes.ASM9) {
                override fun visitMethod(
                    access: Int,
                    name: String,
                    descriptor: String,
                    signature: String?,
                    exceptions: Array<out String>?
                ): MethodVisitor {
                    val made = calls.getOrPut(name + descriptor) { mutableListOf() }
                    return object : MethodVisitor(Opcodes.ASM9) {
                        override fun visitMethodInsn(
                            opcode: Int,
                            owner: String,
                            name: String,
                            descriptor: String,
                            isInterface: Boolean
                        ) {
                            made += Call(owner, name, descriptor)
                        }
                    }
                }
            },
            ClassReader.SKIP_DEBUG
        )
        return calls
    }

    private data class Call(val owner: String, val name: String, val descriptor: String)
}
