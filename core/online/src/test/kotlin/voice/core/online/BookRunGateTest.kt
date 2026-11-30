package voice.core.online

import org.junit.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BookRunGateTest {

  private val gate = BookRunGate()

  @Test
  fun `one run per book at a time`() {
    assertTrue(gate.tryAcquire("A|b1"))
    assertFalse(gate.tryAcquire("A|b1"))
  }

  @Test
  fun `a different book runs in parallel`() {
    assertTrue(gate.tryAcquire("A|b1"))
    assertTrue(gate.tryAcquire("A|b2"))
    assertTrue(gate.tryAcquire("B|b1"))
  }

  @Test
  fun `releasing lets the next run in`() {
    assertTrue(gate.tryAcquire("A|b1"))
    gate.release("A|b1")
    assertTrue(gate.tryAcquire("A|b1"))
  }
}
