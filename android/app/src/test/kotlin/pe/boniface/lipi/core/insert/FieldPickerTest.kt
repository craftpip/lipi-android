package pe.boniface.lipi.core.insert

import com.google.common.truth.Truth.assertThat
import pe.boniface.lipi.core.insert.FieldPicker.Field
import org.junit.Test

class FieldPickerTest {
    private fun field(bottom: Int, inputType: Int = 0x1, password: Boolean = false, last: Boolean = false) = Field(inputType, password, bottom, last)

    @Test
    fun theLowestFieldUnlessOneWasUsedLast() {
        assertThat(FieldPicker.pick(listOf(field(200), field(2_000), field(900)))).isEqualTo(1)
        assertThat(FieldPicker.pick(listOf(field(200, last = true), field(2_000)))).isEqualTo(0)
    }

    @Test
    fun neverAPasswordNumberOrAddressField() {
        val refused = listOf(
            field(2_000, password = true), field(2_000, inputType = 0x81), field(2_000, inputType = 0x2),
            field(2_000, inputType = 0x3), field(2_000, inputType = 0x11), field(2_000, password = true, last = true),
        )
        assertThat(FieldPicker.pick(refused)).isNull()
        assertThat(FieldPicker.pick(refused + field(100))).isEqualTo(refused.size)
        assertThat(FieldPicker.pick(emptyList())).isNull()
    }
}
