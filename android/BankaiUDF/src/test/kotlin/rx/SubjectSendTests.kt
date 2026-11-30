package rx

import io.zheref.bankai.udf.rx.ZSubjectOf
import io.zheref.bankai.udf.rx.send
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class SubjectSendTests {

    @Test
    fun sendEmitsTheValueIntoTheSubject() = runTest {
        val subject: ZSubjectOf<Int> = MutableSharedFlow(replay = 1)

        subject.send(42)

        assertEquals(listOf(42), subject.replayCache)
    }

    @Test
    fun sendEmitsEveryValueInOrder() = runTest {
        val subject: ZSubjectOf<String> = MutableSharedFlow(replay = 3)

        subject.send("a")
        subject.send("b")
        subject.send("c")

        assertEquals(listOf("a", "b", "c"), subject.replayCache)
    }
}
