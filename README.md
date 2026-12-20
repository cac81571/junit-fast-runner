# JUnit Fast Runner

`mvn test` の毎回起動の待ち時間を省き、純粋な Java の JUnit 5 テスト（Playwright Java テストなど）を **クラス単位・メソッド単位で即座に再コンパイル＆実行** できる単独デスクトップツール（Swing + FlatLaf）です。

## 主な特徴

- **JVM常駐 + インクリメンタル `javac`**：JDK標準の `ToolProvider.getSystemJavaCompiler()` を使い、変更された `.java` ファイルだけをJVM内で高速コンパイルします。
- **クラスローダー完全隔離**：実行のたびに新しい `URLClassLoader`（`PlatformClassLoader` 親）を作成するため、親クラス（`BaseTest` 等）やテストクラスの修正が即座に反映され、ランナー本体とテスト対象プロジェクトの依存ライブラリも衝突しません。
- **単一ワーカースレッド実行**：コンパイル・テスト実行をすべて固定の単一スレッドで処理するため、UIが固まらず、Playwright Java のスレッド制約（同一スレッドからの操作）も維持されます。
- **クラス指定 / メソッド指定実行**：左のツリーからクラスまたはメソッドを選んでダブルクリックまたは `F5` / `Ctrl+Enter` で即実行できます（`@Test`, `@ParameterizedTest`, `@RepeatedTest`, `@TestFactory` 対応）。
- **`junit-platform-launcher` 自動補完**：テスト対象プロジェクトの `pom.xml` に `junit-platform-launcher` が入っていない場合でも、ローカルの `~/.m2` またはランナー内蔵のフォールバックJARを自動補完して動作します。

## 動作要件

- **JDK 17 以上**（JRE不可：インメモリコンパイルに `javac` API を使用するため、必ず JDK の `java` / `javaw` で起動してください）
- テスト対象プロジェクトの初回のみ Maven（`mvn` / `mvn.cmd`）で `cp.txt` を生成する必要があります。

## Windows での起動・使い方

1. ZIPを展開し、フォルダ内の `run.bat` をダブルクリックして起動します。
   - コマンドプロンプトから起動する場合：
     ```bat
     java -Dfile.encoding=UTF-8 -jar target\junit-fast-runner.jar
     ```
2. 上部の **「参照...」** ボタンから、実行したい Maven テストプロジェクトのフォルダを選択します（自動で `src/test/java` がスキャンされます）。
3. **初回（または `pom.xml` の依存変更時）のみ**、**「cp.txt更新」** ボタンを押します。
   - プロジェクト直下で `mvn.cmd dependency:build-classpath -Dmdep.outputFile=cp.txt` が実行され、依存JAR一覧 `cp.txt` が生成されます。
4. 左のツリーから実行したい **クラス** または **メソッド** を選択し、以下のいずれかで実行します：
   - **「実行 (F5)」** ボタン
   - ツリーの項目を **ダブルクリック**
   - キーボードの **`F5`** または **`Ctrl + Enter`**
5. テストコードをエディタで修正して保存したら、そのままもう一度 `F5` を押すだけで差分コンパイル＆再実行されます。

### システムプロパティ（`-D` オプション）の指定

上部の **「システムプロパティ」** 欄にスペース区切りで指定できます（実行後に元の値へ自動復元されます）。

```text
-Dheadless=false -DcdpUrl=http://127.0.0.1:9222
```

### フル再コンパイル

定数（`static final`）や親クラスのメソッドシグネチャを大きく変更したときなど、差分コンパイルで不整合が出た場合は **「フル再コンパイル」** にチェックを入れて実行してください（通常は差分コンパイル失敗時に自動でフル再コンパイルへフォールバックします）。

## CLIモード（ヘッドレス実行）

自動検証やスクリプト連携用に `--cli` オプションも備えています。

```bat
java -jar target\junit-fast-runner.jar --cli --project sample-project --list
java -jar target\junit-fast-runner.jar --cli --project sample-project --class com.example.LoginTest --method loginSuccess -Dheadless=false
```

## 自分でビルドする場合

```bat
mvn package
```

`target\junit-fast-runner.jar`（実行可能 Fat JAR）が生成されます。

## 注意点・制限事項

- コンパイル出力はテスト対象プロジェクトの `target/fast-runner-classes` に書き出されます。
- `pom.xml` の依存関係を変更した場合は、再度 **「cp.txt更新」** を実行してください。
- JUnit 5（Jupiter）専用です。JUnit 4 テストを動かす場合は対象プロジェクトの依存に `junit-vintage-engine` を追加してください。
- `@Nested` 内部クラスの個別メソッド指定は未対応です（外側のクラス単位で実行してください）。
