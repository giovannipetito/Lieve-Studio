package com.petito.lievestudio.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import com.petito.lievestudio.domain.text.Language
import com.petito.lievestudio.domain.text.Localized
import com.petito.lievestudio.strings.text
import org.jetbrains.compose.resources.StringResource

/** Lingua corrente dell'interfaccia, fornita dalla radice della finestra. */
val LocalLanguage = staticCompositionLocalOf { Language.DEFAULT }

/** Voce di strings.xml nella lingua corrente. */
@Composable
@ReadOnlyComposable
fun StringResource.localized(vararg args: Any?): String = text(*args)[LocalLanguage.current]

/** Testo di stato o di esito nella lingua corrente. */
@Composable
@ReadOnlyComposable
fun Localized.localized(): String = this[LocalLanguage.current]
