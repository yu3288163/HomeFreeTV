package com.hometv.app.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.hometv.app.R
import com.hometv.app.data.Channel
import com.hometv.app.data.SettingsStore

class CategoryAdapter(
    private val onClick: (Int) -> Unit,
    private val onFocused: (Int) -> Unit = {}
) : RecyclerView.Adapter<CategoryAdapter.VH>() {

    private val items = mutableListOf<String>()
    var selected = 0
        private set

    fun submit(list: List<String>, selected: Int) {
        items.clear(); items.addAll(list)
        this.selected = selected
        notifyDataSetChanged()
    }

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val tv: TextView = v.findViewById(R.id.tv_name)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_category, parent, false))

    override fun getItemCount() = items.size

    override fun onBindViewHolder(h: VH, pos: Int) {
        h.tv.text = items[pos]
        h.tv.isSelected = pos == selected
        h.itemView.setOnClickListener { onClick(pos) }
        // 遥控器焦点移到某分类时自动选中并回调，右侧频道列表跟随刷新
        h.itemView.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus && pos != selected) {
                val old = selected
                selected = pos
                notifyItemChanged(old)
                notifyItemChanged(pos)
                onFocused(pos)
            }
        }
    }
}

class ChannelAdapter(private val settings: SettingsStore, private val onClick: (Channel, Int) -> Unit) :
    RecyclerView.Adapter<ChannelAdapter.VH>() {

    private val items = mutableListOf<Channel>()
    private var current = -1

    fun submit(list: List<Channel>, current: Int) {
        items.clear(); items.addAll(list)
        this.current = current
        notifyDataSetChanged()
    }

    fun highlight(idx: Int) {
        current = idx
        notifyDataSetChanged()
    }

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val tvName: TextView = v.findViewById(R.id.tv_name)
        val tvNum: TextView = v.findViewById(R.id.tv_num)
        val tvFav: TextView = v.findViewById(R.id.tv_fav)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_channel, parent, false))

    override fun getItemCount() = items.size

    override fun onBindViewHolder(h: VH, pos: Int) {
        val ch = items[pos]
        h.tvName.text = ch.name
        h.tvNum.text = ch.number.toString()
        h.tvNum.visibility = if (settings.hideChannelNumber) View.GONE else View.VISIBLE
        h.tvFav.visibility = if (settings.isFavorite(ch.name)) View.VISIBLE else View.GONE
        h.itemView.isActivated = pos == current
        h.tvName.isActivated = pos == current
        h.tvNum.isActivated = pos == current
        h.itemView.setOnClickListener { onClick(ch, pos) }
        h.itemView.setOnLongClickListener {
            settings.toggleFavorite(ch.name)
            notifyItemChanged(pos)
            true
        }
    }
}

class EpgAdapter(
    private val settings: SettingsStore,
    private val onCatchup: (com.hometv.app.data.EpgItem) -> Unit,
    private val onAppointment: (com.hometv.app.data.EpgItem) -> Unit
) : RecyclerView.Adapter<EpgAdapter.VH>() {

    private val items = mutableListOf<com.hometv.app.data.EpgItem>()
    private val catchup = mutableListOf<com.hometv.app.data.EpgItem>()

    fun submit(list: List<com.hometv.app.data.EpgItem>, catchupList: List<com.hometv.app.data.EpgItem>) {
        items.clear(); items.addAll(list)
        catchup.clear(); catchup.addAll(catchupList)
        notifyDataSetChanged()
    }

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val tv: TextView = v.findViewById(R.id.tv_epg_text)
        val tvTag: TextView = v.findViewById(R.id.tv_tag)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_epg, parent, false))

    override fun getItemCount() = items.size + catchup.size

    override fun onBindViewHolder(h: VH, pos: Int) {
        if (pos < catchup.size) {
            val item = catchup[pos]
            h.tv.text = item.spanText()
            h.tvTag.visibility = View.VISIBLE
            h.tvTag.text = "回看"
            h.itemView.setOnClickListener { onCatchup(item) }
            h.itemView.setOnLongClickListener { onAppointment(item); true }
        } else {
            val item = items[pos - catchup.size]
            h.tv.text = item.spanText()
            h.tvTag.visibility = View.GONE
            h.itemView.isActivated = System.currentTimeMillis() in item.start until item.end
            h.itemView.setOnClickListener { onAppointment(item) }
        }
    }
}
