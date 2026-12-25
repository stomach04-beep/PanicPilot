import java.time.Duration

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.example.panicpilot"
    compileSdk {
        version = release(36) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "com.example.panicpilot"
        minSdk = 31
        targetSdk = 36
        versionCode = 47
        // 2026-12-13 v2.3.26: 見出しに歯車と設定画面を足し、市場・日本株・米国株・金のタブの並び順を入れ替えられるようにした（共通部品 TabOrder・APP_RULES.md A9）
        // 2026-12-13 v2.3.27: どの段のタブも長押しして、そのまま左右に動かせば並べ替えられるようにした（TabOrderLongPress・各タブに位置を知らせる slot）
        // 2026-12-10 v2.3.25: 画面の取得失敗の文も日本語の決まった文に（例外の原文はログだけ・APP_RULES H1・横断点検 B12）
        // 2026-12-09 v2.3.23: 米国・過去局面の16枚を「日付・名前＋代表成績」の見出しにたたむ（FoldSection・最新の局面だけ開く）
        // 2026-10-24 v2.3.15: 損益・騰落率の色（プラス緑・マイナス赤）を手直し前の仕様に戻した（ユーザー指示）
        // 2026-10-15 v2.3.10: 日次チェックを毎日16:30のアラーム（setExactAndAllowWhileIdle の自己連鎖）で起動。
        // 24時間周期は前回の実行から数えるので遅れが翌日へ持ち越されていた（18:01→19:30）。周期ジョブは保険として残す
        // 2026-10-15 v2.3.9: 日次チェックから通信の条件を外す（裏の通信を止められると起動せず失敗通知も黙るため・LESSON-262）／
        // 履歴タブに電池最適化の除外カード／取得失敗の通知で未除外なら除外を促す
        // 2026-10-05 v2.3.8: nikkei225jp.com がデータファイルの置き場所を変え（10-04）、日経平均・騰落レシオ・日経VIの
        // 取得が404で止まっていたのを修正。控えURLを新しい場所へ直し、404のときは参照元ページの <script src> から
        // ファイル名で置き場所を探して取り直す（次にフォルダが変わっても追従）
        // 2026-09-26 v2.3.7: 点灯・買い増し・高値圏の通知を「状態が続く間は1回だけ」に（毎営業日の同じ通知をやめる・LESSON-211）
        // 2026-09-25 v2.3.6: 取得が戻ったら取得失敗通知を消す／保存ファイルが壊れていたら別名へ退避してから初期化
        // 2026-10-25 v2.3.17: 損益・増減の色を＋赤・−青に（APP_RULES.md B3）
        // 2026-11-01 v2.3.19: 見出しの左にアプリアイコン、見出しの後ろに Gemini で描いた絵（案3-3・UiKit の HeaderBackdrop／HeaderAppIcon）
        // 2026-11-15 v2.3.20: 取得失敗の通知の理由を日本語に（英語の原文はログと端末内の記録へ）
        // 2026-12-22 v2.3.28: 出動を記録すると出動タブが落ちるのを修正（文の中の「%」の書き方）・文字が大きいときの縦割れと欠けを直した（PC の画面試験で発見）
        // 2026-12-24 v2.3.29: 日経VI・VIX が取れなかった回の点灯の通知で「確信度は標準」「VIXが30未満」と言い切らず「不明」と書く
        //                    （金額の勧めは同じ半分。画面の表示に合わせた。12-24 点検）
        versionName = "2.3.31" // 2026-12-25 v2.3.31: 日本・米国のタブ「出動」を「買い計画」に改名／ 2026-12-25 v2.3.30: 通知の文を今の決まりに合わせた（点灯は新しい1回か続きかを出し分け・米国と1306はしごは参考の表示・消灯は定期の買いは予定どおり）／2026-11-29 v2.3.22: UiKit 8章（下落率・5日リターン・1306の価格を光らせる／推移グラフをなぞって読む／3段の買いと1306の段を StepProgress で）／2026-11-29: タブの中身を下に引いて更新（PullToRefreshBox）／2026-11-15: 取得失敗の通知の理由を日本語に／2026-10-24: 見出しと中身の境目に1本の線（v2.3.15: 損益・騰落率の色を手直し前に戻した／v2.3.14: 見た目を表示の決まり UiKit に）

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    // WorkManager: background task scheduler (no foreground service needed)
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}

// ---- PC の画面試験の土台（AndroidStudioProjects の pc_screen_setup.py が入れた。スマホに入る物は変わらない） ----
android {
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                // この PC は空きメモリが少ないので上限を決める。固まったときは10分で打ち切る
                it.maxHeapSize = "1024m"
                it.maxParallelForks = 1
                // スマホと同じ字体で描く（字体は phone_font.py が作る）
                val phoneFonts = File(System.getProperty("user.home"), ".pc-screen-fonts")
                if (File(phoneFonts, "fonts").isDirectory) it.classpath = files(phoneFonts) + it.classpath
                it.timeout.set(Duration.ofMinutes(10))
                // 試験で本当に動いた部品の記録。変えた画面が試験に入っているかを quiet_install.py が見る
                it.jvmArgs("-Xlog:class+load=info:file=build/pc-classes.log")
            }
        }
    }
}

dependencies {
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("androidx.test.espresso:espresso-core:3.7.0")
}
