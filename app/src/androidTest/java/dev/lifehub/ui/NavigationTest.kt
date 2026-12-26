package dev.lifehub.ui

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import dev.lifehub.MainActivity
import org.junit.Rule
import org.junit.Test

/** Non-destructive tour; the test does not require records or an active network. */
class NavigationTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private fun loaded(text: String): SemanticsNodeInteraction {
        ui.waitUntil(15000) { ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        return ui.onAllNodesWithText(text).onFirst()
    }

    @Test fun navigateAndCancel() {
        loaded("Календарь").performClick()
        loaded("+ Добавить").performScrollTo().performClick()
        loaded("Отмена").performClick()
        loaded("Назад").performClick()
        loaded("Области").performClick()
        loaded("Финансы").performScrollTo().performClick()
        loaded("Назад").performClick()
        loaded("Дом").assertExists()
        loaded("Назад").performClick()
        loaded("Настройки").performClick()
        loaded("Тёмное").performScrollTo().assertExists()
        loaded("‹  Сегодня").performClick()
        ui.onNodeWithText("Архив", substring = true).performClick()
        loaded("Добавить документ или фото").assertExists()
        ui.onNodeWithText("Корзина", substring = true).performClick()
        loaded("Назад").performClick()
        loaded("Назад").performClick()
        loaded("Что нужно сделать?").assertExists()
    }
}
