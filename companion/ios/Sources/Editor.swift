import SwiftUI
import WebKit

struct Editor: View {
    let session: Session
    @Environment(\.dismiss) var dismiss
    @State private var confirmClose = false
    @State private var failed = false
    @State private var attempt = 0
    @State private var busy = true

    var body: some View {
        NavigationStack {
            ZStack {
                charcoal
                if failed {
                    ContentUnavailableView {
                        Label("TV unavailable", systemImage: "wifi.exclamationmark")
                    } description: {
                        Text("Check the TV is awake, Web Configuration is enabled and both devices are on the same network.")
                    } actions: {
                        Button("Retry") { attempt += 1; failed = false; busy = true }
                    }
                } else {
                    Browser(session: session, failed: $failed, busy: $busy).id(attempt)
                    if busy { ProgressView().controlSize(.large).padding().background(.thinMaterial, in: Capsule()) }
                }
            }
            .navigationTitle(session.room.name).navigationBarTitleDisplayMode(.inline)
            .toolbar { Button("Done") { if failed { dismiss() } else { confirmClose = true } } }
            .alert("Leave this TV?", isPresented: $confirmClose) {
                Button("Leave", role: .destructive) { dismiss() }
                Button("Keep editing", role: .cancel) {}
            } message: { Text("Unsaved edits will be lost.") }
        }
    }
}

struct Browser: UIViewRepresentable {
    let session: Session
    @Binding var failed: Bool
    @Binding var busy: Bool

    func makeCoordinator() -> Delegate { Delegate(self) }

    func makeUIView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration()
        config.websiteDataStore = WKWebsiteDataStore(forIdentifier: session.room.id)
        config.preferences.javaScriptCanOpenWindowsAutomatically = false
        let view = WKWebView(frame: .zero, configuration: config)
        view.navigationDelegate = context.coordinator
        view.uiDelegate = context.coordinator
        view.allowsLinkPreview = false
        view.isOpaque = false
        context.coordinator.open(view)
        return view
    }

    func updateUIView(_ view: WKWebView, context: Context) {}
    static func dismantleUIView(_ view: WKWebView, coordinator: Delegate) {
        view.stopLoading()
        view.navigationDelegate = nil
        view.uiDelegate = nil
    }

    @MainActor
    class Delegate: NSObject, WKNavigationDelegate, WKUIDelegate {
        let parent: Browser
        init(_ parent: Browser) { self.parent = parent }

        func open(_ view: WKWebView) {
            // Block requests to other servers, including cross-device fetches in the web editor.
            let origin = parent.session.room.origin
            let canonical = origin.hasSuffix(":80") ? String(origin.dropLast(3)) : origin
            let filter = "^" + canonical.replacingOccurrences(of: ".", with: "[.]") + "/"
            let rules = """
            [{"trigger":{"url-filter":".*"},"action":{"type":"block"}},
             {"trigger":{"url-filter":"\(filter)"},"action":{"type":"ignore-previous-rules"}},
             {"trigger":{"url-filter":"^data:image/"},"action":{"type":"ignore-previous-rules"}}]
            """
            WKContentRuleListStore.default().compileContentRuleList(forIdentifier: "local-" + parent.session.room.id.uuidString,
                encodedContentRuleList: rules) { [weak view, weak self] list, _ in
                guard let self, let view else { return }
                guard let list else { self.parent.failed = true; return }
                view.configuration.userContentController.add(list)
                view.load(URLRequest(url: self.parent.session.url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 15))
            }
        }

        func webView(_ view: WKWebView, decidePolicyFor action: WKNavigationAction,
                     decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
            let expected = parent.session.url
            guard action.targetFrame?.isMainFrame == true, let url = action.request.url,
                  url.scheme == "http", url.host == expected.host, (url.port ?? 80) == expected.port,
                  url.user == nil, url.password == nil, url.query == nil, url.path.isEmpty || url.path == "/" else {
                decisionHandler(.cancel)
                return
            }
            decisionHandler(.allow)
        }

        func webView(_ view: WKWebView, decidePolicyFor response: WKNavigationResponse,
                     decisionHandler: @escaping (WKNavigationResponsePolicy) -> Void) {
            guard let http = response.response as? HTTPURLResponse, (200..<300).contains(http.statusCode),
                  http.mimeType == "text/html" else {
                decisionHandler(.cancel)
                parent.failed = true
                return
            }
            decisionHandler(.allow)
        }

        func webView(_ view: WKWebView, didFinish navigation: WKNavigation!) { parent.busy = false }
        func webView(_ view: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
            if (error as NSError).code != NSURLErrorCancelled { parent.failed = true }
        }
        func webView(_ view: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
            webView(view, didFail: navigation, withError: error)
        }
        func webViewWebContentProcessDidTerminate(_ view: WKWebView) { parent.failed = true }

        func webView(_ view: WKWebView, runJavaScriptConfirmPanelWithMessage message: String,
                     initiatedByFrame frame: WKFrameInfo, completionHandler: @escaping (Bool) -> Void) {
            guard frame.isMainFrame, var presenter = view.window?.rootViewController else { completionHandler(false); return }
            while let next = presenter.presentedViewController { presenter = next }
            guard !(presenter is UIAlertController) else { completionHandler(false); return }
            let alert = UIAlertController(title: parent.session.room.name, message: message, preferredStyle: .alert)
            alert.addAction(UIAlertAction(title: "Cancel", style: .cancel) { _ in completionHandler(false) })
            alert.addAction(UIAlertAction(title: "OK", style: .default) { _ in completionHandler(true) })
            presenter.present(alert, animated: true)
        }
    }
}
