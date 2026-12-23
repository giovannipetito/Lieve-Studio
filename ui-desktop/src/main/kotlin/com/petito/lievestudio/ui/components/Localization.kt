package com.petito.lievestudio.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import com.petito.lievestudio.domain.text.Language
import com.petito.lievestudio.domain.text.Localized

/** Lingua corrente dell'interfaccia, fornita dalla radice della finestra. */
val LocalLanguage = staticCompositionLocalOf { Language.DEFAULT }

/** Testo di [com.petito.lievestudio.strings.Strings], di stato o di esito nella lingua corrente. */
@Composable
@ReadOnlyComposable
fun Localized.localized(): String = this[LocalLanguage.current]
