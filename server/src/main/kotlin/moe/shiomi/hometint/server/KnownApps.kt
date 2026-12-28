// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright 2026 汐見未央 (ShiomiMio). Part of HomeTint (see LICENSE).
package moe.shiomi.hometint.server

/**
 * What widely used apps are called where their package name doesn't say it ("微信" is com.tencent.mm): a wish typed by
 * someone who hasn't the app on their phone gives its name only ([WishMatch.find]). A line: its packages, "=", its names.
 */
internal object KnownApps {
    private const val LIST = """
com.tencent.mm = 微信, WeChat, Weixin, ウィーチャット, 위챗
com.tencent.mobileqq = QQ, 手机QQ, 腾讯QQ
com.tencent.tim = TIM, 腾讯TIM
com.tencent.wework = 企业微信, WeCom, WeChat Work
com.tencent.wemeet.app = 腾讯会议, Tencent Meeting, VooV Meeting
com.tencent.qqlive = 腾讯视频, Tencent Video, WeTV
com.tencent.qqmusic = QQ音乐, QQ Music
com.tencent.androidqqmail = QQ邮箱, QQ Mail
com.tencent.mtt = QQ浏览器, QQ Browser
com.tencent.weread = 微信读书, WeRead
com.tencent.docs = 腾讯文档, Tencent Docs
com.tencent.map = 腾讯地图, Tencent Maps
com.tencent.news = 腾讯新闻, Tencent News
com.tencent.android.qqdownloader = 应用宝
com.eg.android.AlipayGphone = 支付宝, Alipay
com.taobao.taobao = 淘宝, 手机淘宝, Taobao
com.taobao.idlefish = 闲鱼, 咸鱼, Xianyu, Goofish
com.tmall.wireless = 天猫, 手机天猫, Tmall
com.alibaba.android.rimet = 钉钉, DingTalk
com.alicloud.databox = 阿里云盘
com.cainiao.wireless = 菜鸟, 菜鸟裹裹
com.autonavi.minimap = 高德地图, 高德, Amap
com.jingdong.app.mall = 京东, JD, JD.com
com.xunmeng.pinduoduo = 拼多多, Pinduoduo
com.sankuai.meituan = 美团, Meituan
com.sankuai.meituan.takeoutnew = 美团外卖
com.dianping.v1 = 大众点评, 点评
me.ele = 饿了么, Eleme, Ele.me, 淘宝闪购
com.sdu.didi.psnger = 滴滴出行, 滴滴, DiDi
com.MobileTicket = 铁路12306, 12306
ctrip.android.view = 携程旅行, 携程, Ctrip, Trip.com
com.Qunar = 去哪儿旅行, 去哪儿
com.ss.android.ugc.aweme = 抖音, Douyin
com.ss.android.ugc.aweme.lite = 抖音极速版
com.zhiliaoapp.musically, com.ss.android.ugc.trill = TikTok, 国际版抖音, 抖音国际版
com.ss.android.article.news = 今日头条, 头条, Toutiao
com.ss.android.article.video = 西瓜视频
com.ss.android.lark = 飞书, Feishu
com.larksuite.suite = Lark
com.larus.nova = 豆包, Doubao
com.dragon.read = 番茄小说, 番茄免费小说
com.lemon.lv = 剪映
com.lemon.lvoverseas = CapCut
com.smile.gifmaker = 快手, Kuaishou
com.kuaishou.nebula = 快手极速版
com.xingin.xhs = 小红书, RedNote, Xiaohongshu, RED
tv.danmaku.bili, com.bilibili.app.in = 哔哩哔哩, bilibili, B站, ビリビリ
com.sina.weibo = 微博, 新浪微博, Weibo
com.zhihu.android = 知乎, Zhihu
com.douban.frodo = 豆瓣, Douban
com.baidu.searchbox = 百度, 手机百度, Baidu
com.baidu.tieba = 百度贴吧, 贴吧, Tieba
com.baidu.netdisk = 百度网盘, 百度云, Baidu Netdisk
com.baidu.BaiduMap = 百度地图, Baidu Maps
com.UCMobile = UC浏览器, UC, UC Browser
com.quark.browser = 夸克, 夸克浏览器, Quark
com.qiyi.video = 爱奇艺, iQIYI
com.youku.phone = 优酷, 优酷视频, Youku
com.hunantv.imgo.activity = 芒果TV
com.netease.cloudmusic = 网易云音乐, 网易云, NetEase Cloud Music
com.netease.mail = 网易邮箱, 网易邮箱大师
com.netease.newsreader.activity = 网易新闻
com.kugou.android = 酷狗音乐, 酷狗, Kugou
cn.kuwo.player = 酷我音乐, 酷我, Kuwo
com.luna.music = 汽水音乐
com.coolapk.market = 酷安, Coolapk
cn.wps.moffice_eng, cn.wps.moffice_i18n = WPS, WPS Office, 金山办公
com.moonshot.kimichat = Kimi
com.deepseek.chat = DeepSeek, 深度求索
com.unionpay = 云闪付
com.achievo.vipshop = 唯品会
com.shizhuang.duapp = 得物
com.lucky.luckyclient = 瑞幸咖啡, 瑞幸, Luckin Coffee
com.greenpoint.android.mc10086.activity = 中国移动
com.sinovatech.unicom.ui = 中国联通
com.ct.client = 中国电信
cn.gov.tax.its = 个人所得税
com.taptap = TapTap
com.valvesoftware.android.steam.community = Steam
com.twitter.android = X, Twitter, 推特, ツイッター, 트위터
com.facebook.katana = Facebook, 脸书, 臉書, フェイスブック, 페이스북
com.facebook.orca = Messenger, Facebook Messenger
com.instagram.android = Instagram, インスタグラム, インスタ, 인스타그램
com.instagram.barcelona = Threads
com.whatsapp = WhatsApp
com.whatsapp.w4b = WhatsApp Business
org.telegram.messenger, org.telegram.messenger.web = Telegram, 电报, 電報, テレグラム, 텔레그램
org.thoughtcrime.securesms = Signal
com.google.android.youtube = YouTube, 油管, ユーチューブ, 유튜브
com.google.android.apps.youtube.music = YouTube Music
com.google.android.gm = Gmail
com.google.android.googlequicksearchbox = Google, 谷歌
com.google.android.apps.maps = Google Maps, 谷歌地图, Google 地图, Google 地圖, Google マップ
com.google.android.apps.docs = Google Drive, Drive, Google 云端硬盘, Google 雲端硬碟, Google ドライブ
com.google.android.apps.walletnfcrel = Google Wallet, Google 钱包, Google ウォレット
com.google.android.apps.tachyon = Google Meet, Meet, Google Duo
com.google.android.apps.magazines = Google News, Google 新闻, Google ニュース
com.google.android.apps.bard = Gemini
com.google.android.apps.authenticator2 = Google Authenticator, Authenticator, Google 身份验证器
com.android.vending = Google Play, Play Store, Google Play 商店, Play 商店, Google Play ストア
com.android.chrome = Chrome, Google Chrome, 谷歌浏览器
com.microsoft.emmx = Edge, Microsoft Edge
com.microsoft.office.officehubrow = Microsoft 365, Microsoft 365 Copilot, Office
com.microsoft.skydrive = OneDrive
com.openai.chatgpt = ChatGPT
com.anthropic.claude = Claude
com.reddit.frontpage = Reddit
com.amazon.mShop.android.shopping, in.amazon.mShop.android.shopping = Amazon, 亚马逊, 亞馬遜, アマゾン
com.amazon.kindle = Kindle
com.ubercab = Uber
com.ubercab.eats = Uber Eats
com.booking = Booking.com, Booking, 缤客
com.paypal.android.p2pmobile = PayPal
com.netflix.mediaclient = Netflix, 网飞, 奈飞, ネットフリックス, 넷플릭스
com.disney.disneyplus = Disney+, Disney Plus
us.zoom.videomeetings = Zoom
com.apple.android.music = Apple Music
mark.via, mark.via.gp = Via, Via浏览器
app.revanced.android.youtube = ReVanced, YouTube ReVanced
org.thunderdog.challegram = Telegram X
jp.naver.line.android = LINE, ライン, 라인
jp.ne.paypay.android.app = PayPay, ペイペイ
com.kouzoh.mercari = メルカリ, Mercari
jp.co.yahoo.android.yjtop = Yahoo! JAPAN, ヤフー
com.kakao.talk = KakaoTalk, 카카오톡, カカオトーク
com.nhn.android.search = NAVER, 네이버
"""

    /** Names ([WishMatch.key]) and the packages called so. */
    val names: Map<String, Set<String>> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val out = HashMap<String, MutableSet<String>>()
        for (line in LIST.lines().filter { it.isNotBlank() }) {
            val packages = line.substringBefore('=').split(',').map { it.trim() }
            for (name in line.substringAfter('=').split(',')) out.getOrPut(WishMatch.key(name)) { LinkedHashSet() } += packages
        }
        out
    }
}
