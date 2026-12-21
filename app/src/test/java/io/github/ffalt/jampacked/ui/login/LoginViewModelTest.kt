package io.github.ffalt.jampacked.ui.login

import io.github.ffalt.jampacked.data.auth.AuthRepository
import io.github.ffalt.jampacked.data.auth.LastLogin
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Test

class LoginViewModelTest {
    private val auth: AuthRepository = mockk()

    @Test
    fun `prefills the server and username of an expired session`() {
        every { auth.lastLogin } returns LastLogin("http://host:4040", "someone")

        val state = LoginViewModel(auth, mockk()).state.value

        assertEquals("http://host:4040", state.server)
        assertEquals("someone", state.username)
    }

    @Test
    fun `starts with the defaults when no session expired`() {
        every { auth.lastLogin } returns null

        assertEquals(LoginUiState(), LoginViewModel(auth, mockk()).state.value)
    }
}
