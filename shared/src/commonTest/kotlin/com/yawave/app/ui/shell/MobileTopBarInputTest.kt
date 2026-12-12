package com.yawave.app.ui.shell

import com.yawave.app.ui.state.AppRoute
import kotlin.test.Test
import kotlin.test.assertEquals

class MobileTopBarInputTest {
    @Test
    fun typingUpdatesVisibleQueryBeforeCallingTheScreen() {
        val controller = MobileTopBarController(initialRoute = AppRoute.Search)
        val visibleQueriesDuringCallback = mutableListOf<String?>()
        controller.update(
            token = Any(),
            searchConfig = MobileTopBarSearchConfig(
                query = "",
                placeholder = "Search",
                onQueryChange = { visibleQueriesDuringCallback += controller.searchConfig?.query },
            ),
        )

        // Screen registration is refreshed in a composition side effect. Input
        // must be echoed immediately, including multiple edits before that frame.
        val onQueryChange = controller.searchConfig!!.onQueryChange
        onQueryChange("r")
        onQueryChange("ro")
        onQueryChange("rock")

        assertEquals(listOf<String?>("r", "ro", "rock"), visibleQueriesDuringCallback)
        assertEquals("rock", controller.searchConfig?.query)

        onQueryChange("")
        assertEquals("", controller.searchConfig?.query)
    }

    @Test
    fun updatedScreenQueryAndCallbackReplacePreviousInput() {
        val controller = MobileTopBarController(initialRoute = AppRoute.Search)
        val token = Any()
        var firstCallbackCalls = 0
        var latestQuery = ""
        controller.update(
            token = token,
            searchConfig = MobileTopBarSearchConfig(
                query = "rock",
                placeholder = "Search",
                onQueryChange = { firstCallbackCalls++ },
            ),
        )
        controller.searchConfig!!.onQueryChange("rocks")
        controller.update(
            token = token,
            searchConfig = MobileTopBarSearchConfig(
                query = "jazz",
                placeholder = "Search",
                onQueryChange = { latestQuery = it },
            ),
        )

        assertEquals("jazz", controller.searchConfig?.query)
        controller.searchConfig!!.onQueryChange("jazz piano")
        assertEquals("jazz piano", controller.searchConfig?.query)
        assertEquals("jazz piano", latestQuery)
        assertEquals(1, firstCallbackCalls)
    }
}
