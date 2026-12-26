package pe.boniface.lipi.core.insert

import pe.boniface.lipi.core.text.FieldKind

/** Which text field on the screen a take goes to when none has focus. */
object FieldPicker {
    /** A field showing on the screen: [bottom] is its lower edge, [lastUsed] whether it was the last one to have focus. */
    data class Field(val inputType: Int, val isPassword: Boolean, val bottom: Int, val lastUsed: Boolean)

    /**
     * The index in [fields] of the one last used, else of the lowest (a chat's message box sits under its search box);
     * null when none will do. Never a password, number, phone or date field, nor one for web addresses: a browser's
     * address bar is no place for a take.
     */
    fun pick(fields: List<Field>): Int? = fields.indices
        .filter { FieldKind.isDictatable(fields[it].inputType, fields[it].isPassword) && !isAddress(fields[it].inputType) }
        .maxWithOrNull(compareBy({ fields[it].lastUsed }, { fields[it].bottom }))

    private fun isAddress(inputType: Int) =
        (inputType and FieldKind.CLASS_MASK) == FieldKind.TYPE_CLASS_TEXT && (inputType and FieldKind.VARIATION_MASK) == 0x10
}
