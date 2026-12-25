package com.companion.cc.data.theme

import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** MIT synthetic triangles and textures, from the pinned runtime's renderer conformance tests. */
internal fun avatarFixture(file: File, missingTexture: Boolean = false, duplicateModel: Boolean = false) {
    val assets = InstrumentationRegistry.getInstrumentation().context.assets
    ZipOutputStream(file.outputStream()).use { zip ->
        fun add(name: String, bytes: ByteArray) {
            zip.putNextEntry(ZipEntry("测试/$name"))
            zip.write(bytes)
            zip.closeEntry()
        }
        val settings = """{"Version":3,"FileReferences":{
            "Moc":"mesh.moc3", "Textures":["tex0.png","tex1.png","tex2.png","tex3.png"],
            "Expressions":[{"Name":"Happy","File":"happy.exp3.json"}],
            "Motions":{"TapBody":[{"File":"tap.motion3.json"}]}}}""".encodeToByteArray()
        add("mesh.model3.json", settings)
        if (duplicateModel) add("another.model3.json", settings)
        add("happy.exp3.json", """{"Type":"Live2D Expression","FadeInTime":0,"FadeOutTime":0,
            "Parameters":[{"Id":"P0","Value":-1,"Blend":"Overwrite"}]}""".encodeToByteArray())
        add("tap.motion3.json", """{"Version":3,"Meta":{"Duration":1,"Fps":30,"Loop":false,
            "AreBeziersRestricted":true,"CurveCount":1,"TotalSegmentCount":1,"TotalPointCount":2,
            "UserDataCount":0,"TotalUserDataSize":0,"FadeInTime":0,"FadeOutTime":0},
            "Curves":[{"Target":"Parameter","Id":"P0","Segments":[0,-1,0,1,1]}]}""".encodeToByteArray())
        add("mesh.moc3", assets.open("mesh/render00-v1.moc3").use { it.readBytes() })
        for (n in 0..3) {
            if (missingTexture && n == 1) continue
            add("tex$n.png", assets.open("mesh/tex$n.png").use { it.readBytes() })
        }
    }
}
