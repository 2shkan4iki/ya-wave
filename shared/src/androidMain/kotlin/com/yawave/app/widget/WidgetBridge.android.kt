package com.yawave.app.widget

actual object WidgetBridge {
    @Volatile
    private var quickItemsListener: ((List<WidgetQuickItem>) -> Unit)? = null

    fun registerQuickItemsListener(listener: ((List<WidgetQuickItem>) -> Unit)?) {
        quickItemsListener = listener
    }

    actual fun updateQuickItems(items: List<WidgetQuickItem>) {
        quickItemsListener?.invoke(items)
    }
}
