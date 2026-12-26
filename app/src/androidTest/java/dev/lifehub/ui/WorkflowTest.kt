package dev.lifehub.ui

import android.os.Build
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import dev.lifehub.MainActivity
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/**
 * Writes synthetic data; run only on a disposable, empty AVD with -e fixtures yes.
 * The check takes place before any UI mutation. Production records are never cleared.
 */
class WorkflowTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private fun button(label: String): SemanticsNodeInteraction {
        ui.waitUntil(15000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
        return ui.onAllNodesWithText(label).onFirst()
    }

    private fun click(label: String) = button(label).performClick()
    private fun field(index: Int, text: String) {
        ui.onAllNodes(hasSetTextAction())[index].performTextReplacement(text)
    }
    private fun scroll(label: String) {
        ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(label))
    }

    @Test fun offlineDay() {
        assumeTrue(Build.HARDWARE in setOf("ranchu", "goldfish") &&
            InstrumentationRegistry.getArguments().getString("fixtures") == "yes")
        click("Покупки")
        field(1, "Тестовое молоко, тестовый хлеб")
        ui.onAllNodes(hasSetTextAction())[1].performImeAction()
        click("Добавить по отдельности")
        button("Покупки · 2").assertExists()
        scroll("Тестовое молоко")
        ui.onAllNodes(isToggleable()).onFirst().performClick()
        button("Выполнено · 1").assertExists()
        click("Отменить")
        button("Выполнено · 0").assertExists()
        click("Области")
        click("Транспорт")
        click("Добавить объект")
        field(0, "Авто QA")
        click("Сохранить")
        button("Авто QA").assertExists()
        scroll("Замена масла")
        click("Замена масла")
        field(2, "12000")
        click("Дополнительно")
        field(3, "2450")
        click("Сохранить")
        ui.waitUntil(10000) { ui.onAllNodesWithText("Сохранить").fetchSemanticsNodes().isEmpty() }
        scroll("Назад")
        click("Назад")
        click("Назад")
        click("Финансы")
        button("Итого  -2450 ₽").assertExists()
        click("Назад")
        click("Назад")
        click("Календарь")
        click("+ Добавить")
        field(0,"Тестовая задача")
        click("Сохранить")
        scroll("Тестовая задача")
        button("Тестовая задача").assertExists()
    }
}
