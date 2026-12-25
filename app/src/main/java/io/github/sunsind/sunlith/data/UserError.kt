package io.github.sunsind.sunlith.data

import android.content.Context
import androidx.annotation.StringRes
import java.util.Locale

internal class UserError(
    @param:StringRes val resource: Int,
    english: String,
    vararg val arguments: Any,
) : IllegalArgumentException(if (arguments.isEmpty()) english else String.format(Locale.ROOT, english, *arguments)) {
    fun localizedMessage(context: Context): String = context.getString(resource, *arguments)
}
