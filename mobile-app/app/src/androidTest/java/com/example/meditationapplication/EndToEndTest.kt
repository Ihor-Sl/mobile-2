package com.example.meditationapplication

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import java.util.UUID

/** Дії користувача на екранах додатка із запущеним сервером: npm run server:up. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class EndToEndTest {

    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(LocalNetworkRule()).around(compose)

    private val container get() = (compose.activity.application as MeditationApp).container
    private val email = "e2e-${UUID.randomUUID()}@example.com"

    @Before
    fun setUp() = runBlocking<Unit> { container.accountRepository.logout(force = true) }

    @After
    fun tearDown() = runBlocking<Unit> { container.accountRepository.logout(force = true) }

    @Test
    fun accountLifecycle() {
        // Гість додає медитацію до обраного
        clickText("Медитації")
        waitFor(hasContentDescription("Додати в обране"))
        compose.onAllNodesWithContentDescription("Додати в обране").onFirst().performClick()
        waitFor(hasContentDescription("Прибрати з обраного"))

        // Реєстрація передає обране на сервер
        openSettings()
        clickText("Увійти")
        clickText("Немає акаунта? Зареєструватися")
        submitCredentials("Зареєструватися")
        waitForSignedIn()
        assertEquals(1, favorites())

        // Вихід очищає пристрій, вхід повертає дані із сервера
        clickText("Вийти")
        waitFor(hasText("Необов'язково: збереже прогрес на сервері"))
        assertEquals(0, favorites())
        clickText("Увійти")
        submitCredentials("Увійти")
        waitForSignedIn()
        assertEquals(1, favorites())

        // Ручна синхронізація показує час
        clickText("Синхронізувати")
        waitFor(hasText("Остання:", substring = true))

        // Скасування не видаляє акаунт, підтвердження — видаляє
        clickText("Видалити акаунт")
        clickInDialog("Скасувати")
        compose.onNodeWithText(email).assertIsDisplayed()
        clickText("Видалити акаунт")
        clickInDialog("Видалити")
        waitFor(hasText("Необов'язково: збереже прогрес на сервері"))
        assertEquals(0, favorites())

        // Увійти у видалений акаунт неможливо
        clickText("Увійти")
        submitCredentials("Увійти")
        waitFor(hasText("Неправильний email або пароль"))
    }

    @Test
    fun shortPasswordIsRejected() {
        openSettings()
        clickText("Увійти")
        clickText("Немає акаунта? Зареєструватися")
        submitCredentials("Зареєструватися", password = "short")
        waitFor(hasText("Перевірте email. Пароль має містити від 8 символів"))
    }

    private fun openSettings() {
        clickText("Головна")
        waitFor(hasContentDescription("Налаштування"))
        compose.onNodeWithContentDescription("Налаштування").performClick()
        waitFor(hasText("Оформлення"))
    }

    private fun submitCredentials(button: String, password: String = "password123") {
        waitFor(hasSetTextAction() and hasText("Email"))
        compose.onNode(hasSetTextAction() and hasText("Email")).performTextInput(email)
        compose.onNode(hasSetTextAction() and hasText("Пароль")).performTextInput(password)
        compose.onNode(hasText(button) and isButton).performClick()
    }

    private fun clickText(text: String) {
        waitFor(hasText(text))
        val node = compose.onAllNodes(hasText(text)).onFirst()
        if (compose.onAllNodes(hasText(text) and hasAnyAncestor(hasScrollAction())).fetchSemanticsNodes().isNotEmpty()) {
            node.performScrollTo()
        }
        node.performClick()
    }

    private fun clickInDialog(text: String) {
        waitFor(isDialog())
        compose.onNode(hasText(text) and hasAnyAncestor(isDialog())).performClick()
    }

    /** Пункт синхронізації є лише в Налаштуваннях після входу. */
    private fun waitForSignedIn() {
        waitFor(hasText("Синхронізувати"))
        compose.onNodeWithText(email).assertIsDisplayed()
    }

    private fun waitFor(matcher: SemanticsMatcher) = compose.waitUntilAtLeastOneExists(matcher, 15_000)

    private fun favorites() = runBlocking { container.meditationRepository.getFavorites().first().size }

    private val isButton = SemanticsMatcher("is button") {
        it.config.getOrNull(SemanticsProperties.Role) == Role.Button
    }
}
