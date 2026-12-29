package app.morphe.patches.shared.misc.settings.preference

enum class InputType(val type: String) {
    TEXT("text"),
    TEXT_CAP_CHARACTERS("textCapCharacters"),
    TEXT_MULTI_LINE("textMultiLine"),
    TEXT_PASSWORD("textPassword"),
    NUMBER("number"),
    NUMBER_SIGNED("numberSigned"),
    NUMBER_DECIMAL("numberDecimal"),
}
