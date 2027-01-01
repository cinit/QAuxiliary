/*
 * QAuxiliary - An Xposed module for QQ/TIM
 * Copyright (C) 2019-2026 QAuxiliary developers
 * https://github.com/cinit/QAuxiliary
 *
 * This software is an opensource software: you can redistribute it
 * and/or modify it under the terms of the GNU General Public License
 * as published by the Free Software Foundation; either
 * version 3 of the License, or any later version as published
 * by QAuxiliary contributors.
 *
 * This software is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 *
 * You should have received a copy of the General Public License
 * along with this software.
 * If not, see
 * <https://github.com/cinit/QAuxiliary/blob/master/LICENSE.md>.
 */

package io.github.lifelikelemon.hook.history.search

import android.app.Activity
import io.github.qauxv.config.ConfigManager
import io.github.qauxv.util.Initiator
import io.github.qauxv.util.QQVersion
import io.github.qauxv.util.dexkit.DexDeobfsProvider.getCurrentBackend
import io.github.qauxv.util.hostInfo
import java.lang.reflect.Modifier

/** Only the tested build uses fixed obfuscated names. Resolve ambiguous signatures during QA preparation. */
internal object HistoryBindings {
    const val UI = "com.tencent.qqnt.chathistory.ui."
    const val MEMBER = UI + "troopMember.history."
    private const val BASE = UI + "base.BaseHistoryViewModel"
    private const val MODEL = MEMBER + "viewmodel.TroopMemberHistoryViewModel"
    private const val PAGE = MEMBER + "TroopMemberHistoryFragment"
    private const val CATEGORY = UI + "category.viewModel.ChatHistoryCategoryViewModel"
    private const val MENU = UI + "menu.ChatHistoryMenuFragment"
    val exact get() = hostInfo.versionCode == QQVersion.QQ_9_3_50
    private val cacheKey get() = "BetterChatHistory.bindings.v1.${hostInfo.versionCode}"
    private val fixed = listOf(
        "Y1", "Xe", UI + "category.b", MEMBER + "data.b\$a", MEMBER + "data.b\$b",
        MEMBER + "data.datasource.a", MENU + "\$contentView\$2\$1\$1\$3\$4\$1\$1"
    )

    private fun names(): List<String>? {
        if (exact) return fixed
        return ConfigManager.getCache().getString(cacheKey)?.split('|')?.takeIf { it.size == fixed.size }
    }

    val needsScan get() = names() == null

    fun scan(): Boolean {
        if (!needsScan) return true
        getCurrentBackend().use { backend ->
            val dex = backend.getDexKitBridge()
            fun methods(name: String) = requireNotNull(dex.getClassData(name)).methods
            val peer = methods(BASE).single { method ->
                method.methodSign == "()Ljava/lang/String;" && method.invokes.any { it.className == "kotlin.Lazy" && it.name == "getValue" }
            }
            val first = methods(PAGE).single { method ->
                method.paramTypeNames == listOf(PAGE, "java.util.List") && method.invokes.any {
                    it.name == "setData" && it.methodSign == "(Ljava/util/List;)V"
                }
            }
            val pager = methods(CATEGORY).single {
                it.methodSign == "(Landroidx/fragment/app/FragmentManager;)Landroidx/viewpager/widget/PagerAdapter;"
            }.invokes.single {
                it.isConstructor && it.methodSign == "(Ljava/util/List;Landroidx/fragment/app/FragmentManager;Lkotlin/jvm/functions/Function1;)V"
            }
            // The two load actions expose a list. The click action exposes a Context and a row instead.
            val actions = methods(MODEL).single { it.name == "handleIntent" && it.paramCount == 1 }.invokes
                .filter { it.methodSign == "()Ljava/util/List;" }.map { it.className }.distinct()
            fun action(vararg signatures: String) = actions.single { owner ->
                methods(owner).any { it.isConstructor && it.methodSign in signatures }
            }
            val source = dex.findMethod {
                searchPackages(MEMBER + "data.datasource")
                matcher {
                    paramCount = 2
                    returnType = "java.util.List"
                }
            }.single { it.paramTypeNames == listOf(it.className, "java.util.ArrayList") }
            val selector = dex.findMethod {
                searchPackages(UI + "menu")
                matcher { usingStrings("categorySelectKey") }
            }.filter { it.className.startsWith(MENU + "\$") && "categorySelectKey" in it.usingStrings }
                .map { it.className }.distinct().single()
            val found = listOf(
                peer.name, first.name, pager.className, action("(Ljava/util/List;)V"),
                action("(Ljava/util/List;JJJ)V", "(JJJLjava/util/List;)V"), source.className, selector
            )
            Resolved(found, false)
            ConfigManager.getCache().apply {
                putString(cacheKey, found.joinToString("|"))
                save()
            }
        }
        return true
    }

    val current by lazy { Resolved(requireNotNull(names()), exact) }

    internal class Resolved(names: List<String>, private val exact: Boolean) {
        private fun Class<*>.method(key: String, result: String, vararg args: String, static: Boolean = false) =
            declaredMethods.single { m ->
                (!exact || m.name == key) && Modifier.isStatic(m.modifiers) == static && m.returnType.name == result &&
                    m.parameterTypes.map { it.name } == args.asList()
            }.apply { isAccessible = true }

        private val base = Initiator.loadClass(BASE)
        val member = Initiator.loadClass(PAGE)
        val vm = Initiator.loadClass(MODEL)
        val adapter = Initiator.loadClass(names[2])
        val firstAction = Initiator.loadClass(names[3])
        val moreAction = Initiator.loadClass(names[4])
        val source = Initiator.loadClass(names[5])
        val selection = Initiator.loadClass(names[6]).getDeclaredConstructor(Int::class.javaPrimitiveType).apply { isAccessible = true }
        val category = Initiator.loadClass(UI + "category.ChatHistoryCategoryFragment")
        val model = Initiator.loadClass(UI + "base.BaseHistoryFragment").declaredMethods.single {
            it.returnType == base && it.parameterTypes.isEmpty() && Modifier.isFinal(it.modifiers) &&
                Modifier.isPublic(it.modifiers) && !Modifier.isStatic(it.modifiers) && (!exact || it.name == "Ke")
        }
        val type = base.method("X1", "int")
        val peer = base.getDeclaredMethod(names[0])
        val open = base.method("a2", "void", Activity::class.java.name, "java.lang.Class", "kotlin.jvm.functions.Function1")
        val build = Initiator.loadClass(CATEGORY).method("b2", "androidx.viewpager.widget.PagerAdapter", "androidx.fragment.app.FragmentManager")
        val titles = adapter.method("a", "[Ljava.lang.String;")
        val convert = source.method("a", "java.util.List", source.name, "java.util.ArrayList", static = true)
        private val render = member.declaredMethods.filter {
            Modifier.isStatic(it.modifiers) && it.returnType == Void.TYPE && it.parameterTypes.contentEquals(arrayOf(member, List::class.java))
        }
        val first = render.single { it.name == names[1] }
        val more = render.single { it != first && (!exact || it.name == "Ye") }
        val title = member.declaredFields.single {
            it.type.name == "com.tencent.biz.qui.quisecnavbar.QUISecNavBar" && !Modifier.isStatic(it.modifiers) && (!exact || it.name == "C")
        }.apply { isAccessible = true }
        val reset = member.method("Re", "void", PAGE, static = true)
        val cursor = member.method("Ze", "void", PAGE, "long", static = true)

        init {
            check(model.declaringClass.isAssignableFrom(member) && model.declaringClass.isAssignableFrom(Initiator.loadClass(MENU)))
            check(base.isAssignableFrom(vm) && base.isAssignableFrom(build.declaringClass))
            check(build.returnType.isAssignableFrom(adapter))
            check(peer.returnType == String::class.java && !Modifier.isStatic(peer.modifiers))
            check(firstAction.superclass == moreAction.superclass && firstAction != moreAction)
            firstAction.getDeclaredConstructor(List::class.java)
            // We observe QQ's actions, never instantiate them. Older builds place the list last.
            val list = List::class.java
            val long = java.lang.Long.TYPE
            check(moreAction.declaredConstructors.any {
                it.parameterTypes.contentEquals(arrayOf(list, long, long, long)) ||
                    (!exact && it.parameterTypes.contentEquals(arrayOf(long, long, long, list)))
            })
            check(render.size == 2 && open.parameterTypes.last().isAssignableFrom(selection.declaringClass))
            first.isAccessible = true
            more.isAccessible = true
        }
    }
}
