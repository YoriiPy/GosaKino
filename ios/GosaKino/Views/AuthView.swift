import SwiftUI

/// Registration / login: name, email, password, then a 6-digit code.
/// Black AniMovie-style background, pink accent, Liquid Glass card
/// with iPhone-style specular highlights (see Theme.glassCard).
struct AuthView: View {
    @EnvironmentObject private var store: Store
    @Environment(\.openURL) private var openURL
    @State private var modeRegister = true
    @State private var name = ""
    @State private var email = ""
    @State private var password = ""
    @State private var code = ""
    @State private var codeSent = false
    @State private var localCode: String?
    @State private var errorText: String?
    @State private var busy = false
    @State private var botCode: String?

    var body: some View {
        ZStack {
            AmbientBackground()
            ScrollView {
                VStack(spacing: 22) {
                    Spacer(minLength: 40)
                    Wordmark(size: 40)
                    Text(modeRegister ? "Создай аккаунт GosaKino"
                                      : "Войди в GosaKino")
                        .font(.title2.weight(.bold))
                        .foregroundStyle(Theme.text)
                    VStack(spacing: 14) {
                        if modeRegister {
                            field("Имя", text: $name, icon: "person.fill")
                        }
                        field("Почта", text: $email, icon: "envelope.fill",
                              keyboard: .emailAddress)
                        SecureField("Пароль", text: $password)
                            .textContentType(modeRegister ? .newPassword : .password)
                            .padding(15)
                            .background(Theme.surfaceRaised,
                                        in: RoundedRectangle(cornerRadius: 14))
                            .foregroundStyle(Theme.text)
                        if codeSent {
                            field("Код из письма, 6 цифр", text: $code,
                                  icon: "number", keyboard: .numberPad)
                            if let localCode {
                                Text("Сервер почты не настроен, код для владельца: \(localCode)")
                                    .font(.footnote)
                                    .foregroundStyle(Theme.accentBright)
                                    .multilineTextAlignment(.center)
                            } else {
                                Text("Код отправлен на почту, действует 10 минут")
                                    .font(.footnote).foregroundStyle(Theme.muted)
                            }
                        }
                        if let errorText {
                            Text(errorText)
                                .font(.footnote.weight(.semibold))
                                .foregroundStyle(Theme.danger)
                                .multilineTextAlignment(.center)
                        }
                        Button { Task { await submit() } } label: {
                            Text(buttonTitle)
                                .font(.headline)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 15)
                        }
                        .buttonStyle(.glassProminent)
                        .tint(Theme.accent)
                        .disabled(busy)
                        // Bot login: button -> @VideoSoboyBot -> Start ->
                        // bot syncs the account back to the app.
                        if let botCode {
                            Text("В боте нажми Start. Код синхронизации: \(botCode)")
                                .font(.footnote.weight(.semibold))
                                .foregroundStyle(Theme.accentBright)
                                .multilineTextAlignment(.center)
                            Button { Task { await confirmBot(code: botCode) } } label: {
                                Text(busy ? "Проверяю бота…" : "Я нажал Start в боте")
                                    .font(.headline)
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 13)
                            }
                            .buttonStyle(.glass)
                            .disabled(busy)
                        } else {
                            Button { startBotLogin() } label: {
                                Label("Войти через Telegram-бота",
                                      systemImage: "paperplane.fill")
                                    .font(.headline)
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 13)
                            }
                            .buttonStyle(.glass)
                        }
                        Button(modeRegister
                               ? "Уже есть аккаунт? Войти"
                               : "Нет аккаунта? Зарегистрироваться") {
                            modeRegister.toggle()
                            codeSent = false
                            errorText = nil
                        }
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(Theme.accentBright)
                    }
                    .padding(22)
                    .glassCard(radius: 26)
                    Text("Владелец определяется первым аккаунтом, зритель только смотрит")
                        .font(.caption).foregroundStyle(Theme.muted)
                        .multilineTextAlignment(.center)
                    Spacer(minLength: 30)
                }
                .padding(.horizontal, 22)
            }
        }
    }

    private var buttonTitle: String {
        if busy { return "Подожди…" }
        if codeSent { return "Подтвердить код" }
        return modeRegister ? "Зарегистрироваться" : "Войти"
    }

    private func field(_ title: String, text: Binding<String>, icon: String,
                       keyboard: UIKeyboardType = .default) -> some View {
        HStack(spacing: 10) {
            Image(systemName: icon).foregroundStyle(Theme.accentBright)
            TextField(title, text: text)
                .keyboardType(keyboard)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .foregroundStyle(Theme.text)
        }
        .padding(15)
        .background(Theme.surfaceRaised, in: RoundedRectangle(cornerRadius: 14))
    }

    private func startBotLogin() {
        let code = store.makeBotLoginCode()
        botCode = code
        errorText = nil
        if let url = URL(string:
            "https://t.me/VideoSoboyBot?start=gosakino_\(code)") {
            openURL(url)
        }
    }

    private func confirmBot(code: String) async {
        busy = true
        // Give the bot a few seconds to confirm on the server, then
        // complete the sign-in (locally when no server is configured).
        for _ in 0..<5 {
            if await store.botLoginConfirmed(code: code) { break }
            try? await Task.sleep(nanoseconds: 1_000_000_000)
        }
        busy = false
        store.loginViaBot(name: name)
    }

    private func submit() async {
        errorText = nil
        if codeSent {
            if store.verifyEmailCode(code) { return }
            errorText = "Код не подходит или истёк, запроси новый"
            codeSent = false
            return
        }
        if modeRegister {
            if let error = store.register(name: name, email: email,
                                          password: password) {
                errorText = error
                return
            }
            busy = true
            localCode = await store.requestEmailCode()
            busy = false
            codeSent = true
        } else {
            errorText = store.login(email: email, password: password)
        }
    }
}
