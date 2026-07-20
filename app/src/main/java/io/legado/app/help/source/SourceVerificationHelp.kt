package io.legado.app.help.source

import io.legado.app.constant.AppLog
import io.legado.app.data.entities.BaseSource
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.CacheManager
import io.legado.app.help.IntentData
import io.legado.app.ui.association.VerificationCodeActivity
import io.legado.app.ui.browser.WebViewActivity
import io.legado.app.utils.isMainThread
import io.legado.app.utils.startActivity
import splitties.init.appCtx
import java.util.concurrent.locks.LockSupport
import kotlin.time.Duration.Companion.minutes

/**
 * 源验证
 */
object SourceVerificationHelp {

    private val waitTime = 1.minutes.inWholeNanoseconds

    /**
     * 记录每个书源正在进行的验证
     * 书架刷新等多并发场景下, 同一书源的多个请求会同时触发验证,
     * 通过此表让首个请求弹出验证界面, 其余请求等待并复用同一次验证结果,
     * 避免重复弹出无法点完的验证
     */
    private val verifyingSources = hashMapOf<String, Verifying>()

    private class Verifying {
        val waiters = LinkedHashSet<Thread>()
    }

    private fun getVerificationResultKey(source: BaseSource) =
        getVerificationResultKey(source.getKey())

    private fun getVerificationResultKey(sourceKey: String) = "${sourceKey}_verificationResult"

    /**
     * 获取书源验证结果
     * 图片验证码 防爬 滑动验证码 点击字符 等等
     */
    fun getVerificationResult(
        source: BaseSource?,
        url: String,
        title: String,
        useBrowser: Boolean,
        refetchAfterSuccess: Boolean = true
    ): String {
        source
            ?: throw NoStackTraceException("getVerificationResult parameter source cannot be null")
        require(url.length < 64 * 1024) { "getVerificationResult parameter url too long" }
        check(!isMainThread) { "getVerificationResult must be called on a background thread" }

        val sourceKey = source.getKey()
        val currentThread = Thread.currentThread()

        // 判断是否为该书源本次验证的发起者(leader), 只有 leader 弹出验证界面,
        // 其余并发请求作为等待者复用同一次验证结果
        val isLeader = synchronized(verifyingSources) {
            val verifying = verifyingSources[sourceKey]
            if (verifying == null) {
                verifyingSources[sourceKey] = Verifying().apply { waiters.add(currentThread) }
                true
            } else {
                verifying.waiters.add(currentThread)
                false
            }
        }

        try {
            if (isLeader) {
                clearResult(sourceKey)
                if (!useBrowser) {
                    appCtx.startActivity<VerificationCodeActivity> {
                        putExtra("imageUrl", url)
                        putExtra("sourceOrigin", sourceKey)
                        putExtra("sourceName", source.getTag())
                        putExtra("sourceType", source.getSourceType())
                        IntentData.put(getVerificationResultKey(source), currentThread)
                    }
                } else {
                    startBrowser(source, url, title, true, refetchAfterSuccess)
                }
            } else {
                AppLog.putDebug("书源[${source.getTag()}]验证进行中, 复用本次验证结果")
            }

            var waitUserInput = false
            while (getResult(sourceKey) == null) {
                if (isLeader && !waitUserInput) {
                    AppLog.putDebug("等待返回验证结果...")
                    waitUserInput = true
                }
                LockSupport.parkNanos(this, waitTime)
            }

            return getResult(sourceKey)!!.ifBlank {
                throw NoStackTraceException("验证结果为空")
            }
        } finally {
            synchronized(verifyingSources) {
                verifyingSources[sourceKey]?.let { verifying ->
                    verifying.waiters.remove(currentThread)
                    // 当前书源所有等待者都已取走结果, 清理验证状态与缓存结果
                    if (verifying.waiters.isEmpty()) {
                        verifyingSources.remove(sourceKey)
                        clearResult(sourceKey)
                    }
                }
            }
        }
    }

    /**
     * 启动内置浏览器
     * @param saveResult 保存网页源代码到数据库
     */
    fun startBrowser(
        source: BaseSource?,
        url: String,
        title: String,
        saveResult: Boolean? = false,
        refetchAfterSuccess: Boolean? = true
    ) {
        source ?: throw NoStackTraceException("startBrowser parameter source cannot be null")
        require(url.length < 64 * 1024) { "startBrowser parameter url too long" }
        appCtx.startActivity<WebViewActivity> {
            putExtra("title", title)
            putExtra("url", url)
            putExtra("sourceOrigin", source.getKey())
            putExtra("sourceName", source.getTag())
            putExtra("sourceType", source.getSourceType())
            putExtra("sourceVerificationEnable", saveResult)
            putExtra("refetchAfterSuccess", refetchAfterSuccess)
            IntentData.put(getVerificationResultKey(source), Thread.currentThread())
        }
    }


    fun checkResult(sourceKey: String) {
        getResult(sourceKey) ?: setResult(sourceKey, "")
        // 唤醒该书源所有等待验证结果的线程(包含 leader 与复用结果的并发请求)
        synchronized(verifyingSources) {
            verifyingSources[sourceKey]?.waiters?.forEach { LockSupport.unpark(it) }
        }
        val thread = IntentData.get<Thread>(getVerificationResultKey(sourceKey))
        LockSupport.unpark(thread)
    }

    fun setResult(sourceKey: String, result: String?) {
        CacheManager.putMemory(getVerificationResultKey(sourceKey), result ?: "")
    }

    fun getResult(sourceKey: String): String? {
        return CacheManager.get(getVerificationResultKey(sourceKey))
    }

    fun clearResult(sourceKey: String) {
        CacheManager.delete(getVerificationResultKey(sourceKey))
    }
}
