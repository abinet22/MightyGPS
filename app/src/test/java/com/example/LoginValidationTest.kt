package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.ui.viewmodel.AuthUIState
import com.example.ui.viewmodel.TraccarViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LoginValidationTest {

    @Test
    fun `blank credentials trigger validation error without server call and clear on edit`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val viewModel = TraccarViewModel(app)

        viewModel.submitLogin("http://196.189.119.67:8082/", "   ", "")
        val errorState = viewModel.authUIState.value
        assertTrue(errorState is AuthUIState.Error)
        assertEquals(
            "Please enter both your email and password.",
            (errorState as AuthUIState.Error).message
        )

        viewModel.clearAuthError()
        assertEquals(AuthUIState.Idle, viewModel.authUIState.value)
    }

    @Test
    fun `missing password triggers validation error without server call`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val viewModel = TraccarViewModel(app)

        viewModel.submitLogin("http://196.189.119.67:8082/", "user@example.com", "")
        assertTrue(viewModel.authUIState.value is AuthUIState.Error)
    }
}
