package org.schabi.newpipe.local.subscription.item

import android.view.View
import androidx.core.view.isVisible
import com.xwray.groupie.viewbinding.BindableItem
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.SubscriptionGroupsHeaderBinding

class GroupsHeader(
    private val title: String,
    private val onSortClicked: () -> Unit,
    private val onToggleListViewModeClicked: () -> Unit,
    private val onToggleFeedModeClicked: (() -> Unit)? = null,
    var showSortButton: Boolean = true,
    var listViewMode: Boolean = true,
    var isVideosMixedMode: Boolean = false
) : BindableItem<SubscriptionGroupsHeaderBinding>() {
    companion object {
        const val PAYLOAD_UPDATE_ICONS = 1
    }

    override fun getLayout(): Int = R.layout.subscription_groups_header

    override fun bind(
        viewBinding: SubscriptionGroupsHeaderBinding,
        position: Int,
        payloads: MutableList<Any>
    ) {
        if (payloads.contains(PAYLOAD_UPDATE_ICONS)) {
            updateIcons(viewBinding)
            return
        }

        super.bind(viewBinding, position, payloads)
    }

    override fun bind(viewBinding: SubscriptionGroupsHeaderBinding, position: Int) {
        viewBinding.headerTitle.text = if (isVideosMixedMode) "Subscribed Videos" else title
        viewBinding.headerSort.setOnClickListener { onSortClicked() }
        viewBinding.headerToggleViewMode.setOnClickListener { onToggleListViewModeClicked() }
        viewBinding.headerToggleFeedMode.setOnClickListener { onToggleFeedModeClicked?.invoke() }
        updateIcons(viewBinding)
    }

    override fun initializeViewBinding(view: View) = SubscriptionGroupsHeaderBinding.bind(view)

    private fun updateIcons(viewBinding: SubscriptionGroupsHeaderBinding) {
        viewBinding.headerToggleViewMode.setImageResource(
            if (listViewMode) R.drawable.ic_apps else R.drawable.ic_list
        )
        viewBinding.headerToggleFeedMode.setImageResource(
            if (isVideosMixedMode) R.drawable.ic_rss_feed else R.drawable.ic_subscriptions
        )
        viewBinding.headerSort.isVisible = showSortButton
    }
}
