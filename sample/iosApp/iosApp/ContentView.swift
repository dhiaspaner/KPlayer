import UIKit
import SwiftUI
import SampleApp

struct ComposeView: UIViewControllerRepresentable {
    func makeCoordinator() -> StudioHost { StudioHost() }

    func makeUIViewController(context: Self.Context) -> UIViewController {
        context.coordinator.controller()
    }

    static func dismantleUIViewController(_ controller: UIViewController, coordinator: StudioHost) { coordinator.close() }

    func updateUIViewController(_ uiViewController: UIViewController, context: Self.Context) {}
}

struct ContentView: View {
    var body: some View {
        ComposeView()
            .background(Color.black.ignoresSafeArea())
            .preferredColorScheme(.dark)
    }
}