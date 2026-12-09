package io.github.adorexue.strata.launcher.core.jni

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure JVM checks for the argument marshalling the bridge relies on. */
class StrataNativeTest {

    @Test
    fun descriptorKeepsKeyAndValueOrderAligned() {
        val descriptor = NativeLaunchDescriptor(
            mainClass = "net.minecraft.client.main.Main",
            argv = listOf("--username", "AdoreXue"),
            properties = mapOf(
                "java.library.path" to "/data/app/lib",
                "org.lwjgl.librarypath" to "/data/app/lib",
            ),
        )

        assertEquals(2, descriptor.propertyKeys.size)
        assertEquals(descriptor.propertyKeys.size, descriptor.propertyValues.size)
        assertEquals("/data/app/lib", descriptor.propertyValues[descriptor.propertyKeys.indexOf("java.library.path")])
    }

    @Test
    fun runMainResultTreatsOnlyZeroAsSuccess() {
        assertTrue(RunMainResult(StrataStatus.OK, 0).isSuccess)
        assertTrue(!RunMainResult(StrataStatus.IO, 0).isSuccess)
    }

    @Test
    fun statusCodesMatchTheKernelContract() {
        assertEquals(-1, StrataStatus.INVALID_ARGUMENT)
        assertEquals(-2, StrataStatus.NOT_INITIALIZED)
        assertEquals(-7, StrataStatus.ABI_MISMATCH)
        assertEquals(-12, StrataStatus.INVALID_HANDLE)
        assertEquals("ok", StrataStatus.describe(StrataStatus.OK))
    }
}
