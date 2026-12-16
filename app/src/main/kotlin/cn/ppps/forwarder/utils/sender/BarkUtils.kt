package cn.ppps.forwarder.utils.sender

import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import cn.ppps.forwarder.database.entity.Rule
import cn.ppps.forwarder.entity.MsgInfo
import cn.ppps.forwarder.entity.result.BarkResult
import cn.ppps.forwarder.entity.setting.BarkSetting
import cn.ppps.forwarder.utils.SendUtils
import cn.ppps.forwarder.utils.SettingUtils
import com.google.gson.Gson
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

class BarkUtils {
    companion object {

        fun sendMsg(
            setting: BarkSetting,
            msgInfo: MsgInfo,
            rule: Rule? = null,
            senderIndex: Int = 0,
            logId: Long = 0L,
            msgId: Long = 0L
        ) {
            val title: String = if (rule != null) {
                msgInfo.getTitleForSend(setting.title, rule.regexReplace, rule.title)
            } else {
                msgInfo.getTitleForSend(setting.title)
            }
            val content: String = if (rule != null) {
                msgInfo.getContentForSend(rule.smsTemplate, rule.regexReplace, rule.title)
            } else {
                msgInfo.getContentForSend(SettingUtils.smsTemplate)
            }

            val msgMap: MutableMap<String, Any> = mutableMapOf()
            msgMap["title"] = title
            msgMap["body"] = content
            msgMap["isArchive"] = 1
            if (!TextUtils.isEmpty(setting.group)) msgMap["group"] = setting.group
            if (!TextUtils.isEmpty(setting.icon)) msgMap["icon"] = setting.icon
            if (!TextUtils.isEmpty(setting.level)) msgMap["level"] = setting.level
            if (!TextUtils.isEmpty(setting.sound)) msgMap["sound"] = setting.sound
            if (!TextUtils.isEmpty(setting.badge)) msgMap["badge"] = setting.badge
            if (!TextUtils.isEmpty(setting.url)) {
                val replacedUrl = msgInfo.getContentForSend(setting.url, "", rule?.title ?: "")
                msgMap["url"] = replacedUrl
            }

            if (!TextUtils.isEmpty(setting.call)) msgMap["call"] = setting.call

            //自动复制
            if (TextUtils.isEmpty(setting.autoCopy)) {
                val pattern = Regex("(?<!回复)(验证码|授权码|校验码|检验码|确认码|激活码|动态码|安全码|(验证)?代码|校验代码|检验代码|激活代码|确认代码|动态代码|安全代码|登入码|认证码|识别码|短信口令|动态密码|交易码|上网密码|动态口令|随机码|驗證碼|授權碼|校驗碼|檢驗碼|確認碼|激活碼|動態碼|(驗證)?代碼|校驗代碼|檢驗代碼|確認代碼|激活代碼|動態代碼|登入碼|認證碼|識別碼|一次性密码|[Cc][Oo][Dd][Ee]|[Vv]erification)")
                if (pattern.containsMatchIn(content)) {
                    var code = content.replace("(.*)((代|授权|验证|动态|校验)码|[【\\[].*[】\\]]|[Cc][Oo][Dd][Ee]|[Vv]erification\\s?([Cc]ode)?)\\s?(G-|<#>)?([:：\\s是为]|[Ii][Ss]){0,3}[\\(（\\[【{「]?(([0-9\\s]{4,7})|([\\dA-Za-z]{5,6})(?!([Vv]erification)?([Cc][Oo][Dd][Ee])|:))[」}】\\]）\\)]?(?=([^0-9a-zA-Z]|\$))(.*)".toRegex(), "$7").trim()
                    code = code.replace("\\D*[\\(（\\[【{「]?([0-9]{3}\\s?[0-9]{1,3})[」}】\\]）\\)]?(?=.*((代|授权|验证|动态|校验)码|[【\\[].*[】\\]]|[Cc][Oo][Dd][Ee]|[Vv]erification\\s?([Cc]ode)?))(.*)".toRegex(), "$1").trim()
                    if (code.isNotEmpty()) {
                        msgMap["copy"] = code
                        msgMap["autoCopy"] = 1
                    }
                }
            } else {
                msgMap["copy"] = msgInfo.getContentForSend(setting.autoCopy, "", rule?.title ?: "")
                msgMap["autoCopy"] = 1
            }

            fun complete(success: Boolean, summary: String) {
                val status = if (success) 2 else 0
                SendUtils.updateLogs(logId, status, summary)
                SendUtils.senderLogic(status, msgInfo, rule, senderIndex, msgId)
            }

            val request = try {
                BarkRequest.create(setting, Gson().toJson(msgMap))
            } catch (_: Exception) {
                complete(false, "Invalid Bark URL or encryption settings")
                return
            }
            val client = BarkRequest.client.newBuilder()
                .callTimeout(SettingUtils.requestTimeout.toLong(), TimeUnit.SECONDS)
                .build()
            val retries = SettingUtils.requestRetryTimes
            val delayMs = SettingUtils.requestDelayTime * 1000L
            fun send(attempt: Int) {
                client.newCall(request).enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (e is SSLException) {
                            complete(false, "Bark TLS verification failed")
                        } else if (attempt < retries) {
                            Handler(Looper.getMainLooper()).postDelayed({ send(attempt + 1) }, delayMs * (attempt + 1))
                        } else {
                            complete(false, "Bark network error")
                        }
                    }

                    override fun onResponse(call: Call, response: Response) {
                        response.use {
                            if (!it.isSuccessful) {
                                complete(false, "Bark HTTP ${it.code()}")
                                return
                            }
                            // A server can echo the URL or payload. Retain only the numeric status.
                            val code = try {
                                Gson().fromJson(it.body()?.charStream(), BarkResult::class.java)?.code
                            } catch (_: Exception) {
                                null
                            }
                            complete(code == 200L, if (code == null) "Invalid Bark response" else "Bark $code")
                        }
                    }
                })
            }
            send(0)
        }
    }
}
