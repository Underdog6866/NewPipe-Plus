package org.schabi.newpipe.local.youtube

import android.view.View
import com.xwray.groupie.viewbinding.BindableItem
import org.schabi.newpipe.R
import org.schabi.newpipe.databinding.ListStreamItemBinding
import org.schabi.newpipe.extractor.stream.ContentAvailability
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.util.Localization
import org.schabi.newpipe.util.StreamTypeUtil
import org.schabi.newpipe.util.image.CoilHelper

class YoutubeHomeItem @JvmOverloads constructor(
    val streamInfoItem: StreamInfoItem,
    val onItemClick: (StreamInfoItem) -> Unit,
    val onItemLongClick: ((StreamInfoItem) -> Unit)? = null,
    val layoutRes: Int = R.layout.list_stream_item
) : BindableItem<ListStreamItemBinding>() {

    override fun getLayout(): Int = layoutRes

    override fun initializeViewBinding(view: View): ListStreamItemBinding {
        return ListStreamItemBinding.bind(view)
    }

    override fun bind(viewBinding: ListStreamItemBinding, position: Int) {
        var title = streamInfoItem.name
        if (title.contains("\\")) {
            title = title.replace("\\\"", "\"").replace("\\\\", "\\").replace("\\/", "/")
        }
        if (title == "\\" || title.isBlank()) {
            title = "YouTube Video"
        }
        viewBinding.itemVideoTitleView.text = title

        var uploader = when {
            !streamInfoItem.uploaderName.isNullOrEmpty() && streamInfoItem.uploaderName != "YouTube" && streamInfoItem.uploaderName != "\\" -> streamInfoItem.uploaderName

            !streamInfoItem.uploaderUrl.isNullOrEmpty() && streamInfoItem.uploaderUrl.contains("/@") -> {
                val raw = streamInfoItem.uploaderUrl.substringAfter("/@").substringBefore("/").substringBefore("?")
                "@" + try {
                    java.net.URLDecoder.decode(raw, "UTF-8")
                } catch (e: Exception) {
                    raw
                }
            }

            !streamInfoItem.uploaderUrl.isNullOrEmpty() && streamInfoItem.uploaderUrl.contains("/channel/") -> streamInfoItem.uploaderUrl.substringAfter("/channel/").substringBefore("/").substringBefore("?")

            streamInfoItem.name.contains(" | ") -> streamInfoItem.name.substringAfterLast(" | ").trim()

            else -> "YouTube"
        }
        if (uploader.contains("\\")) {
            uploader = uploader.replace("\\\"", "\"").replace("\\\\", "\\").replace("\\/", "/")
        }
        if (uploader == "\\") {
            uploader = "YouTube"
        }
        viewBinding.itemUploaderView.text = uploader
        viewBinding.itemUploaderView.visibility = View.VISIBLE

        viewBinding.itemThumbnailView.setImageResource(R.drawable.placeholder_thumbnail_video)
        CoilHelper.loadThumbnail(viewBinding.itemThumbnailView, streamInfoItem.thumbnails)

        val context = viewBinding.root.context
        val details = buildString {
            if (streamInfoItem.viewCount >= 0) {
                if (StreamTypeUtil.isLiveStream(streamInfoItem.streamType)) {
                    append(Localization.shortWatchingCount(context, streamInfoItem.viewCount))
                } else {
                    append(Localization.shortViewCount(context, streamInfoItem.viewCount))
                }
            }
            if (!streamInfoItem.textualUploadDate.isNullOrEmpty()) {
                if (isNotEmpty()) append(" • ")
                append(streamInfoItem.textualUploadDate)
            }
        }
        if (details.isNotEmpty()) {
            viewBinding.itemAdditionalDetails.text = details
            viewBinding.itemAdditionalDetails.visibility = View.VISIBLE
        } else if (!streamInfoItem.uploaderName.isNullOrEmpty()) {
            viewBinding.itemAdditionalDetails.visibility = View.GONE
        } else {
            viewBinding.itemAdditionalDetails.text = "YouTube"
            viewBinding.itemAdditionalDetails.visibility = View.VISIBLE
        }

        val isMembership = streamInfoItem.contentAvailability == ContentAvailability.MEMBERSHIP
        viewBinding.itemMembershipBadge.visibility = if (isMembership) View.VISIBLE else View.GONE

        if (streamInfoItem.duration > 0) {
            viewBinding.itemDurationView.text = Localization.getDurationString(streamInfoItem.duration)
            viewBinding.itemDurationView.visibility = View.VISIBLE
        } else if (StreamTypeUtil.isLiveStream(streamInfoItem.streamType)) {
            viewBinding.itemDurationView.setText(R.string.duration_live)
            viewBinding.itemDurationView.visibility = View.VISIBLE
        } else {
            viewBinding.itemDurationView.visibility = View.GONE
        }

        viewBinding.root.setOnClickListener {
            onItemClick(streamInfoItem)
        }
        viewBinding.root.setOnLongClickListener {
            if (onItemLongClick != null) {
                onItemLongClick.invoke(streamInfoItem)
                true
            } else {
                false
            }
        }
    }
}
