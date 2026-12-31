package com.kernova.convert

/** Only consequences of the actual selection are shown at the point of export. */
fun Draft.exportNotices(): List<String> = buildList {
    val o = options
    val selected = if (tool == Tool.EDIT) pages(o.range,items.size).map { items[it-1] } else items
    if (tool==Tool.IMAGE || tool==Tool.PDF) {
        if (selected.any { it.wide }) add("广色域或高位深图片将转为 8 位 sRGB。")
        if (selected.any { it.animated }) add("动图只会导出第一帧。")
        if (tool==Tool.IMAGE && o.format==Format.ICO && selected.any { maxOf(it.w,it.h)>256 })
            add("图标最长边将缩至 256 像素。")
    }
    if (tool==Tool.EDIT) {
        if (o.target=="PDF" && selected.any { it.crop.active })
            add("裁剪只改变 PDF 可见范围，框外内容仍在文件中，不能用于遮密。")
        if (o.target=="TXT") {
            add(if(selected.any { it.crop.active }) "将读取整页文字，包括裁剪框外的内容。" else "只导出已有文字层，扫描图片不会识别为文字。")
            if(selected.any { it.ink.isNotEmpty() }) add("文本不包含手绘标注。")
        }
    }
    if (tool==Tool.MEDIA) {
        val preset=Preset.of(o)
        if (selected.any { it.audio } && (preset.animated || (!preset.audio && o.mute)))
            add("导出后将不含原音轨。")
        if (preset.audio && selected.any { it.kind==Kind.VIDEO }) add("仅提取音频，不保留视频画面。")
    }
    if (tool==Tool.DOCUMENT && selected.any { it.container in DocumentEngine.office })
        add("仅保留提取的正文，插图和原版式会丢失。")
}
