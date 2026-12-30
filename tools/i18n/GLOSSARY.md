# Shared glossary (HomeTint and NavTint)

Both modules use these words for the same things, in all 16 languages. If a word is not here, follow the platform's
own wording (Android, Pixel's Wallpaper & style, the LSPosed manager), then this file's tone rules. When one module
needs a new shared word, add it here first and tell the other.

Languages (both modules): en-US (default), en-GB (only what differs), zh-CN, zh-TW, zh-HK, ja, ko, de, es, fr, pt-BR,
ru, tr, ar (right to left), vi, id (resource folder `values-in`, locale config `id`).

## Tone and form

| Language | Address the user | Notes |
|---|---|---|
| en | imperative, "you" | US spelling; en-GB: colour, licence (noun), customised, cancelled. Sentence case. Apostrophe ’ (en, fr, tr too; strings_gen.py rejects a straight one). |
| zh-CN | 你 | Quotes “”. Labels and snackbars end without 。; body text (status bodies, notices, dialog text) ends with 。. |
| zh-TW | 你 | Quotes 「」. Taiwan words: 程式, 檔案, 資料, 設定, 預設, 復原, 套用, 檢舉, 勾選. |
| zh-HK | 你 | Quotes 「」. Hong Kong words: 記錄, 新增, 剔選, 上載, 讚好, 舉報, 帳戶, 私隱. |
| ja | です・ます | Quotes 「」. Buttons are noun or 〜する forms; snackbars end without 。. |
| ko | -요 / -습니다 polite | Quotes ‘’. Buttons: noun forms (저장, 삭제). |
| de | du | Quotes „“. Infinitive for buttons (Speichern); no Sie. |
| es | tú | Quotes “”. Neutral Spanish (no vosotros, no regionalisms); infinitive for buttons. |
| fr | vous | Quotes « » with no-break spaces inside, and a no-break space before : ? ; !. Infinitive for buttons. Undo is Annuler, as in Android (the same word as Cancel). |
| pt-BR | você | Quotes “”. Brazilian Portuguese; infinitive for buttons. |
| ru | вы (lowercase) | Quotes «». Infinitive for buttons (Сохранить); ё where Android uses it (Тёмная). |
| tr | siz (imperative -in) | Quotes “”. Buttons: verb stem (Kaydet); no case suffix on a placeholder (reword instead). |
| ar | neutral MSA | Quotes «». Start every text with an Arabic word (a text that starts with a Latin name lays out left to right). Right to left; a left-to-right mark (U+200E) after https:// and before @login so they don't flip; no arrows (→ points the wrong way). |
| vi | bạn | Quotes “”. Buttons: short verbs (Lưu). |
| id | Anda | Quotes “”. Buttons: short verbs (Simpan). |

## Terms

Words marked as another app's own come from that app's resources (aapt2 dump): Pixel's Wallpaper & style
(Wallpaper & style, Icons, Minimal, themed icons), ColorOS' launcher label (System Launcher), the LSPosed manager
(scope, its switch names).

| en-US | Meaning | zh-CN | zh-TW | zh-HK | ja | ko | de | es | fr | pt-BR | ru | tr | ar | vi | id |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| Monet icons | icons drawn in the wallpaper colours (the name "Monet" stays) | 莫奈图标 | Monet 圖示 | Monet 圖示 | Monet アイコン | Monet 아이콘 | Monet-Symbole | iconos Monet | icônes Monet | ícones Monet | значки Monet | Monet simgeleri | أيقونات Monet | biểu tượng Monet | ikon Monet |
| themed icons | Android's own setting (Pixel's Wallpaper & style: themed_icon_title; zh keeps the general word) | 主题图标 | 主題圖示 | 主題圖示 | テーマアイコン | 테마 아이콘 | Symboldesigns | iconos temáticos | icônes à thème | ícones com tema | тематические значки | temalı simgeler | الرموز المستوحاة من موضوع معيّن | biểu tượng theo giao diện | ikon bertema |
| color icons | full-colour icons (not Monet) | 彩色图标 | 彩色圖示 | 彩色圖示 | カラーアイコン | 컬러 아이콘 | Farbsymbole | iconos a color | icônes en couleur | ícones coloridos | цветные значки | renkli simgeler | الأيقونات الملونة | biểu tượng màu | ikon berwarna |
| icon library | HomeTint's own set of icons | 图标库 | 圖示庫 | 圖示庫 | アイコンライブラリ | 아이콘 라이브러리 | Symbolbibliothek | biblioteca de iconos | bibliothèque d'icônes | biblioteca de ícones | библиотека значков | simge kitaplığı | مكتبة أيقونات | thư viện biểu tượng | pustaka ikon |
| icon pack | the installable app other launchers read | 图标包 | 圖示包 | 圖示包 | アイコンパック | 아이콘 팩 | Symbolpaket | paquete de iconos | pack d'icônes | pacote de ícones | набор значков | simge paketi | حزمة أيقونات | gói biểu tượng | paket ikon |
| launcher | the home screen app | 桌面 | 桌面 | 桌面 | ランチャー | 런처 | Launcher | launcher | lanceur | launcher | лаунчер | başlatıcı | مشغّل التطبيقات | trình khởi chạy | peluncur |
| System Launcher | ColorOS launcher's application label, as LSPosed's scope list shows it (ru, tr: none, so English); HomeTint's texts take the name of the launcher from the phone | 系统桌面 | 系統桌面 | 系統桌面 | システムランチャー | 시스템 런처 | System-Launcher | Iniciador del sistema | Lanceur système | Iniciador do sistema | System Launcher | System Launcher | مشغّل النظام | Trình khởi tạo hệ thống | Peluncur Sistem |
| home screen | | 主屏幕 | 主畫面 | 主畫面 | ホーム画面 | 홈 화면 | Startbildschirm | pantalla de inicio | écran d'accueil | tela inicial | главный экран | ana ekran | الشاشة الرئيسية | màn hình chính | layar utama |
| app drawer | | 应用抽屉 | 應用程式匣 | 應用程式抽屜 | アプリドロワー | 앱 서랍 | App-Drawer | panel de aplicaciones | liste des applications | gaveta de apps | меню приложений | uygulama çekmecesi | درج التطبيقات | ngăn ứng dụng | laci aplikasi |
| module | LSPosed module | 模块 | 模組 | 模組 | モジュール | 모듈 | Modul | módulo | module | módulo | модуль | modül | الوحدة | mô-đun | modul |
| scope | LSPosed scope (the LSPosed manager's own word) | 作用域 | 範圍 | 範圍 | 適用範囲 | 적용 범위 | Geltungsbereich | ámbito | portée | escopo | область действия | kapsam | النطاق | phạm vi | cakupan |
| root access | | root 权限 | root 權限 | root 權限 | root 権限 | 루트 권한 | Root-Zugriff | acceso root | accès root | acesso root | root-доступ | root erişimi | صلاحية الروت | quyền root | akses root |
| root manager | Magisk, KernelSU… | root 管理器 | root 管理器 | root 管理器 | root 管理アプリ | 루트 관리자 | Root-Manager | gestor de root | gestionnaire root | gerenciador de root | root-менеджер | root yöneticisi | مدير الروت | trình quản lý root | pengelola root |
| Restart launcher | button | 重启桌面 | 重新啟動桌面 | 重新啟動桌面 | ランチャーを再起動 | 런처 다시 시작 | Launcher neu starten | Reiniciar launcher | Redémarrer le lanceur | Reiniciar launcher | Перезапустить лаунчер | Başlatıcıyı yeniden başlat | إعادة تشغيل المشغّل | Khởi động lại trình khởi chạy | Mulai ulang peluncur |
| App's own | icon source: the app's own icon | 应用自带 | 應用程式內建 | 應用程式內置 | アプリ内蔵 | 앱 기본 아이콘 | Von der App | De la aplicación | De l'appli | Do app | Из приложения | Uygulamadan | من التطبيق | Của ứng dụng | Bawaan aplikasi |
| Generated | icon source: made by HomeTint | 自动生成 | 自動產生 | 自動生成 | 自動生成 | 자동 생성 | Generiert | Generado | Générée | Gerado | Сгенерировано | Oluşturulan | مُنشأ تلقائيًا | Tự tạo | Dibuat otomatis |
| System redraw | icon source: ColorOS redraws it | 系统重绘 | 系統重繪 | 系統重繪 | システムの再描画 | 시스템 다시 그리기 | System-Neuzeichnung | Redibujo del sistema | Redessinée par le système | Redesenho do sistema | Перерисовка системой | Sistem yeniden çizimi | إعادة رسم النظام | Hệ thống vẽ lại | Gambar ulang sistem |
| Source order | | 来源顺序 | 來源順序 | 來源次序 | 取得元の順序 | 소스 순서 | Quellenreihenfolge | Orden de fuentes | Ordre des sources | Ordem das fontes | Порядок источников | Kaynak sırası | ترتيب المصادر | Thứ tự nguồn | Urutan sumber |
| Undo | snackbar action | 撤销 | 復原 | 復原 | 元に戻す | 실행취소 | Rückgängig | Deshacer | Annuler | Desfazer | Отменить | Geri al | تراجع | Hoàn tác | Urungkan |
| Back up settings | | 备份设置 | 備份設定 | 備份設定 | 設定をバックアップ | 설정 백업 | Einstellungen sichern | Hacer copia de los ajustes | Sauvegarder les paramètres | Fazer backup das configurações | Резервная копия настроек | Ayarları yedekle | نسخ الإعدادات احتياطيًا | Sao lưu cài đặt | Cadangkan setelan |
| Restore settings | | 恢复设置 | 還原設定 | 還原設定 | 設定を復元 | 설정 복원 | Einstellungen wiederherstellen | Restaurar ajustes | Restaurer les paramètres | Restaurar configurações | Восстановить настройки | Ayarları geri yükle | استعادة الإعدادات | Khôi phục cài đặt | Pulihkan setelan |
| Reset to defaults | | 恢复默认设置 | 還原預設設定 | 還原預設設定 | デフォルトに戻す | 기본값으로 재설정 | Auf Standard zurücksetzen | Restablecer valores predeterminados | Rétablir les valeurs par défaut | Redefinir para o padrão | Сбросить до значений по умолчанию | Varsayılanlara sıfırla | إعادة الضبط على الإعدادات التلقائية | Đặt lại về mặc định | Setel ulang ke default |
| Export logs | | 导出日志 | 匯出記錄 | 匯出記錄 | ログをエクスポート | 로그 내보내기 | Protokolle exportieren | Exportar registros | Exporter les journaux | Exportar registros | Экспорт журналов | Günlükleri dışa aktar | تصدير السجلات | Xuất nhật ký | Ekspor log |
| Settings | | 设置 | 設定 | 設定 | 設定 | 설정 | Einstellungen | Ajustes | Paramètres | Configurações | Настройки | Ayarlar | الإعدادات | Cài đặt | Setelan |
| About | page (HomeTint, whose no-root edition is no module: ja 情報, ru О приложении) | 关于 | 關於 | 關於 | このモジュールについて | 정보 | Über | Acerca de | À propos | Sobre | О модуле | Hakkında | حول | Giới thiệu | Tentang |
| Language | | 语言 | 語言 | 語言 | 言語 | 언어 | Sprache | Idioma | Langue | Idioma | Язык | Dil | اللغة | Ngôn ngữ | Bahasa |
| Follow system | choice | 跟随系统 | 跟隨系統 | 跟隨系統 | システムに従う | 시스템 설정 따르기 | Systemstandard | Según el sistema | Selon le système | Seguir o sistema | Как в системе | Sistemle aynı | حسب النظام | Theo hệ thống | Ikuti sistem |
| Light / Dark | theme choices | 浅色 / 深色 | 淺色 / 深色 | 淺色 / 深色 | ライト / ダーク | 밝게 / 어둡게 | Hell / Dunkel | Claro / Oscuro | Clair / Sombre | Claro / Escuro | Светлая / Тёмная | Açık / Koyu | فاتح / داكن | Sáng / Tối | Terang / Gelap |
| Hide launcher icon | switch | 隐藏桌面图标 | 隱藏主畫面圖示 | 隱藏主畫面圖示 | ホーム画面のアイコンを非表示 | 런처 아이콘 숨기기 | Launcher-Symbol ausblenden | Ocultar icono del launcher | Masquer l'icône du lanceur | Ocultar ícone do launcher | Скрыть значок в лаунчере | Başlatıcı simgesini gizle | إخفاء الأيقونة من المشغّل | Ẩn biểu tượng trình khởi chạy | Sembunyikan ikon peluncur |
| Open source licenses | | 开放源代码许可 | 開放原始碼授權 | 開放原始碼授權 | オープンソース ライセンス | 오픈소스 라이선스 | Open-Source-Lizenzen | Licencias de código abierto | Licences open source | Licenças de código aberto | Лицензии открытого ПО | Açık kaynak lisansları | تراخيص المصادر المفتوحة | Giấy phép nguồn mở | Lisensi open source |
| license | of a library or the app | 许可协议 | 授權條款 | 授權條款 | ライセンス | 라이선스 | Lizenz | licencia | licence | licença | лицензия | lisans | الترخيص | giấy phép | lisensi |
| Community libraries | | 社区图标库 | 社群圖示庫 | 社群圖示庫 | コミュニティのライブラリ | 커뮤니티 라이브러리 | Community-Bibliotheken | Bibliotecas de la comunidad | Bibliothèques de la communauté | Bibliotecas da comunidade | Библиотеки сообщества | Topluluk kitaplıkları | مكتبات المجتمع | Thư viện cộng đồng | Pustaka komunitas |
| Like | | 点赞 | 按讚 | 讚好 | いいね | 좋아요 | Gefällt mir | Me gusta | J'aime | Curtir | Нравится | Beğen | إعجاب | Thích | Suka |
| Bookmark / Bookmarked | private list (收藏) | 收藏 | 收藏 | 收藏 | お気に入りに追加 / お気に入り | 북마크 / 북마크 | Merken / Gemerkt | Guardar / Guardados | Ajouter aux favoris / Favoris | Salvar / Salvos | В закладки / Закладки | Kaydet / Kaydedilenler | إضافة إشارة مرجعية / الإشارات المرجعية | Đánh dấu / Đã đánh dấu | Tandai / Ditandai |
| Support the author | tip link | 打赏作者 | 贊助作者 | 贊助作者 | 作者を支援 | 제작자 후원 | Autor unterstützen | Apoyar al autor | Soutenir l'auteur | Apoiar o autor | Поддержать автора | Yazarı destekle | دعم المؤلف | Ủng hộ tác giả | Dukung pembuat |
| Contributors | About: people who worked on the repository (GitHub's word) | 贡献者 | 貢獻者 | 貢獻者 | コントリビューター | 기여자 | Mitwirkende | Colaboradores | Contributeurs | Colaboradores | Участники | Katkıda bulunanlar | المساهمون | Người đóng góp | Kontributor |
| Privacy policy | | 隐私政策 | 隱私權政策 | 私隱政策 | プライバシーポリシー | 개인정보처리방침 | Datenschutzerklärung | Política de privacidad | Politique de confidentialité | Política de privacidade | Политика конфиденциальности | Gizlilik politikası | سياسة الخصوصية | Chính sách quyền riêng tư | Kebijakan privasi |
| Sign in / Sign out | | 登录 / 退出登录 | 登入 / 登出 | 登入 / 登出 | ログイン / ログアウト | 로그인 / 로그아웃 | Anmelden / Abmelden | Iniciar sesión / Cerrar sesión | Se connecter / Se déconnecter | Entrar / Sair | Войти / Выйти | Oturum aç / Oturumu kapat | تسجيل الدخول / تسجيل الخروج | Đăng nhập / Đăng xuất | Masuk / Keluar |
| account | | 账号 | 帳號 | 帳戶 | アカウント | 계정 | Konto | cuenta | compte | conta | аккаунт | hesap | الحساب | tài khoản | akun |
| Wishing well | the community page to wish for an app's icon in a library | 许愿池 | 許願池 | 許願池 | 願いの泉 | 소원의 우물 | Wunschbrunnen | Pozo de los deseos | Puits à souhaits | Poço dos desejos | Колодец желаний | Dilek kuyusu | بئر الأمنيات | Giếng ước | Sumur harapan |
| wish | one app's icon wished for | 愿望 | 願望 | 願望 | 願いごと | 소원 | Wunsch | deseo | vœu | pedido | желание | dilek | أمنية | điều ước | harapan |
| Report | flag content | 举报 | 檢舉 | 舉報 | 報告 | 신고 | Melden | Denunciar | Signaler | Denunciar | Пожаловаться | Bildir | إبلاغ | Báo cáo | Laporkan |
| Upload / Download | | 上传 / 下载 | 上傳 / 下載 | 上載 / 下載 | アップロード / ダウンロード | 업로드 / 다운로드 | Hochladen / Herunterladen | Subir / Descargar | Publier / Télécharger | Enviar / Baixar | Загрузить / Скачать | Karşıya yükle / İndir | رفع / تنزيل | Tải lên / Tải xuống | Unggah / Unduh |
| Apply | use a library or pack | 应用 | 套用 | 套用 | 適用 | 적용 | Anwenden | Aplicar | Appliquer | Aplicar | Применить | Uygula | تطبيق | Áp dụng | Terapkan |
| Back / Navigate up | the app bar's back arrow (its accessible label is the language's "Back", not Android's "Navigate up" wording, which collides with Move up and reads oddly in fr/es) | 返回 | 返回 | 返回 | 戻る | 뒤로 | Zurück | Atrás | Retour | Voltar | Назад | Geri | رجوع | Quay lại | Kembali |
| Auto | a choice that picks for you (segmented rows: keep it short) | 自动 | 自動 | 自動 | 自動 | 자동 | Auto | Automático | Auto | Automático | Авто | Otomatik | تلقائي | Tự động | Otomatis |

## Words not to use

Checked by `python tools/glossary_check.py` (add `--res <NavTint res folder>` for NavTint's text). Patterns are
regular expressions; the language is a tag (`zh-CN`) or a language (`de`, which also covers its regions).

| Language | Not | Use instead |
|---|---|---|
| en | `\bthis phone\b` | this device |
| en | `app by app` | for individual apps |
| zh-CN | `账户` | 账号 |
| zh-CN | `许可证` | 许可协议 |
| zh-CN | `外形` | 形状 |
| zh-TW | `帳戶` | 帳號 |
| zh-TW | `作用域` | 範圍 (LSPosed's word) |
| zh-HK | `作用域` | 範圍 (LSPosed's word) |
| zh-HK | `帳號` | 帳戶 |
| ja | `ホームアプリ` | ランチャー |
| ja | `サインイン` | ログイン |
| ja | `スコープ` | 適用範囲 (LSPosed's word) |
| de | `Designsymbole` | Symboldesigns (Pixel's word) |
| de | `Anwendungsbereich` | Geltungsbereich (LSPosed's word) |
| de | `Wie System` | Systemstandard |
| es | `Launcher del sistema` | Iniciador del sistema (ColorOS' label) |
| pt | `Launcher do sistema` | Iniciador do sistema (ColorOS' label) |
| ru | `Системный лаунчер` | System Launcher (ColorOS' label) |
| tr | `Sistem başlatıcısı` | System Launcher (ColorOS' label) |
| vi | `Trình khởi chạy hệ thống` | Trình khởi tạo hệ thống (ColorOS' label) |
| fr | `Redessin système` | Redessinée par le système |
| de | `Icon-Paket` | Symbolpaket |
| tr | `[Gg]iriş yap` | oturum aç |
