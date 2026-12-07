package org.schabi.newpipe.account

import android.content.Context
import android.content.SharedPreferences
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

class AccountManagerTest {

    private lateinit var mockContext: Context
    private lateinit var mockPrefs: SharedPreferences

    @Before
    fun setUp() {
        mockContext = mock(Context::class.java)
        mockPrefs = mock(SharedPreferences::class.java)
        `when`(mockContext.applicationContext).thenReturn(mockContext)
        `when`(mockContext.getSharedPreferences(anyString(), anyInt())).thenReturn(mockPrefs)
    }

    @Test
    fun testAccountManagerInitAndGetInstance() {
        val manager = AccountManager.init(mockContext)
        assertNotNull(manager)
        assertSame(manager, AccountManager.getInstance())
    }
}
