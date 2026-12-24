package androidx.compose.ui.res

import androidx.compose.runtime.Composable

/** GBADuo for Linux: Compose for Android's stringResource, from the app's own string tables. */
@Composable
fun stringResource(id: Int, vararg formatArgs: Any?): String = android.content.App.getString(id, *formatArgs)
