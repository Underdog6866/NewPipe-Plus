package org.schabi.newpipe.settings

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import org.schabi.newpipe.R
import org.schabi.newpipe.account.AccountHelper
import org.schabi.newpipe.account.AccountManager
import org.schabi.newpipe.account.YoutubeAuthActivity

class AccountSettingsFragment : PreferenceFragmentCompat() {

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.account_settings, rootKey)
        setupPreferences()
    }

    override fun onResume() {
        super.onResume()
        updatePreferences()
    }

    private fun setupPreferences() {
        findPreference<Preference>("account_login_preference")?.setOnPreferenceClickListener {
            val intent = Intent(requireContext(), YoutubeAuthActivity::class.java)
            startActivity(intent)
            true
        }

        findPreference<Preference>("account_logout_preference")?.setOnPreferenceClickListener {
            AccountHelper.clearYoutubeAccountData()
            AccountManager.getInstance().clear()
            Toast.makeText(requireContext(), "Logged out from YouTube", Toast.LENGTH_SHORT).show()
            updatePreferences()
            true
        }
    }

    private fun updatePreferences() {
        val isLoggedIn = AccountManager.getInstance().isLoggedIn()
        val loginPref = findPreference<Preference>("account_login_preference")
        val logoutPref = findPreference<Preference>("account_logout_preference")
        val statusPref = findPreference<Preference>("account_status_preference")

        if (isLoggedIn) {
            val name = AccountManager.getInstance().getYoutubeAccountName() ?: "Signed In"
            statusPref?.summary = "Logged in as $name"
            loginPref?.isVisible = false
            logoutPref?.isVisible = true
        } else {
            statusPref?.summary = "Not logged in"
            loginPref?.isVisible = true
            logoutPref?.isVisible = false
        }
    }
}
