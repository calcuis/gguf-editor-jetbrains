package com.github.gguf.editor

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.util.xmlb.XmlSerializerUtil

@State(
    name = "com.github.gguf.editor.GgufEditorSettingsState",
    storages = [Storage("GgufEditorPlugin.xml")]
)
class GgufEditorSettingsState : PersistentStateComponent<GgufEditorSettingsState> {

    var maxArrayElements: Int = 25

    override fun getState(): GgufEditorSettingsState = this

    override fun loadState(state: GgufEditorSettingsState) {
        XmlSerializerUtil.copyBean(state, this)
    }

    companion object {
        fun getInstance(): GgufEditorSettingsState =
            ApplicationManager.getApplication().getService(GgufEditorSettingsState::class.java)
    }
}
