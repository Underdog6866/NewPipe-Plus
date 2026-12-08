package org.schabi.newpipe.fragments.list.youtube

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.xwray.groupie.GroupieAdapter
import org.schabi.newpipe.databinding.FragmentYoutubeHomeBinding
import org.schabi.newpipe.fragments.BaseStateFragment
import org.schabi.newpipe.fragments.OnScrollBelowItemsListener
import org.schabi.newpipe.local.youtube.YoutubeHomeItem
import org.schabi.newpipe.local.youtube.YoutubeHomeState
import org.schabi.newpipe.local.youtube.YoutubeHomeViewModel
import org.schabi.newpipe.local.youtube.YoutubeHomeViewModel.FeedType
import org.schabi.newpipe.util.NavigationHelper
import org.schabi.newpipe.util.ThemeHelper.getGridSpanCountStreams

class YoutubeHomeFragment : BaseStateFragment<YoutubeHomeState>() {

    private var _binding: FragmentYoutubeHomeBinding? = null
    private val binding get() = _binding!!

    private lateinit var viewModel: YoutubeHomeViewModel
    private lateinit var groupAdapter: GroupieAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setHasOptionsMenu(true)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentYoutubeHomeBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val factory = YoutubeHomeViewModel.Factory(requireActivity().application)
        viewModel = ViewModelProvider(this, factory)[YoutubeHomeViewModel::class.java]
        viewModel.state.observe(viewLifecycleOwner) { it?.let(::handleResult) }

        groupAdapter = GroupieAdapter().apply {
            setOnItemClickListener { item, _ ->
                if (item is YoutubeHomeItem) {
                    NavigationHelper.openVideoDetailFragment(
                        requireContext(),
                        requireActivity().supportFragmentManager,
                        item.streamInfoItem.serviceId,
                        item.streamInfoItem.url,
                        item.streamInfoItem.name,
                        null,
                        false
                    )
                }
            }
            setOnItemLongClickListener { item, _ ->
                if (item is YoutubeHomeItem) {
                    showInfoItemDialog(item.streamInfoItem)
                    true
                } else {
                    false
                }
            }
        }

        binding.itemsList.apply {
            adapter = groupAdapter
            layoutManager = androidx.recyclerview.widget.LinearLayoutManager(requireContext())
            addOnScrollListener(object : OnScrollBelowItemsListener() {
                override fun onScrolledDown(recyclerView: RecyclerView?) {
                    viewModel.loadMoreContent()
                }
            })
        }

        binding.swipeRefreshLayout.setOnRefreshListener {
            viewModel.loadContent()
        }

        viewModel.setFeedType(FeedType.RECOMMENDATIONS)
    }

    private fun showInfoItemDialog(item: org.schabi.newpipe.extractor.stream.StreamInfoItem) {
        val context = context ?: return
        val activity = activity ?: return
        try {
            org.schabi.newpipe.info_list.dialog.InfoItemDialog.Builder(activity, context, this, item).create().show()
        } catch (e: Exception) {
            org.schabi.newpipe.info_list.dialog.InfoItemDialog.Builder.reportErrorDuringInitialization(e, item)
        }
    }

    override fun handleResult(result: YoutubeHomeState) {
        when (result) {
            is YoutubeHomeState.ProgressState -> showLoading()

            is YoutubeHomeState.LoadedState -> {
                hideLoading()
                binding.swipeRefreshLayout.isRefreshing = result.isLoadingMore
                groupAdapter.clear()
                if (result.items.isEmpty()) {
                    showEmptyState()
                } else {
                    result.items.forEach { streamItem ->
                        groupAdapter.add(
                            YoutubeHomeItem(
                                streamItem,
                                onItemClick = { item ->
                                    NavigationHelper.openVideoDetailFragment(
                                        requireContext(),
                                        requireActivity().supportFragmentManager,
                                        item.serviceId,
                                        item.url,
                                        item.name,
                                        null,
                                        false
                                    )
                                },
                                onItemLongClick = { item ->
                                    showInfoItemDialog(item)
                                }
                            )
                        )
                    }
                }
            }

            is YoutubeHomeState.ErrorState -> {
                hideLoading()
                showEmptyState()
            }
        }
    }

    override fun showLoading() {
        super.showLoading()
        binding.swipeRefreshLayout.isRefreshing = true
        binding.itemsList.visibility = View.GONE
    }

    override fun hideLoading() {
        super.hideLoading()
        binding.swipeRefreshLayout.isRefreshing = false
        binding.itemsList.visibility = View.VISIBLE
    }

    override fun showEmptyState() {
        super.showEmptyState()
        groupAdapter.clear()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        private const val ARG_FEED_TYPE = "arg_feed_type"

        @JvmStatic
        @JvmOverloads
        fun newInstance(feedType: FeedType = FeedType.RECOMMENDATIONS): YoutubeHomeFragment {
            val fragment = YoutubeHomeFragment()
            val args = Bundle().apply {
                putInt(ARG_FEED_TYPE, feedType.ordinal)
            }
            fragment.arguments = args
            return fragment
        }
    }
}
