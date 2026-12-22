package com.petito.lievestudio.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import com.petito.lievestudio.domain.text.Language
import com.petito.lievestudio.domain.text.Localized

/** Lingua corrente dell'interfaccia, fornita dalla radice della finestra. */
val LocalLanguage = staticCompositionLocalOf { Language.DEFAULT }

/** Testo fisso della schermata nelle due lingue. */
@Composable
@ReadOnlyComposable
fun tr(it: String, en: String): String = if (LocalLanguage.current == Language.EN) en else it

/** Testo di stato o esito nella lingua corrente. */
@Composable
@ReadOnlyComposable
fun Localized.localized(): String = this[LocalLanguage.current]
