import AVFoundation
import Foundation
import SwiftUI
import UIKit

struct IPadQRScannerView: View {
    let onScannedChunk: (String) -> Void
    let onDismiss: () -> Void

    @State private var authorizationStatus: AVAuthorizationStatus = AVCaptureDevice.authorizationStatus(for: .video)
    @State private var isCameraAvailable: Bool = AVCaptureDevice.default(for: .video) != nil
    @State private var torchAvailable: Bool = false
    @State private var torchEnabled: Bool = false
    @State private var cameraError: String? = nil

    @State private var collector = QrChunkCollector()
    @State private var progress: QrScanProgress = QrChunkCollector().progress
    @State private var statusBanner: String? = nil
    @State private var statusIsError: Bool = false
    @State private var isCompleted: Bool = false
    @State private var lastInvalidFeedbackAt: Date = .distantPast

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()

            if !isCameraAvailable {
                unavailableView(
                    icon: "camera.metering.unknown",
                    title: "当前设备无可用相机",
                    message: "iPad 模拟器或无后置摄像头环境无法扫码。请返回导入页使用粘贴加密 JSON 或选择 .mdock 文件方式导入。",
                    showSettingsButton: false
                )
            } else if authorizationStatus == .authorized {
                IPadQRScannerCameraRepresentable(
                    torchEnabled: torchEnabled,
                    isScanningActive: !isCompleted,
                    onCodeScanned: { payload in
                        handleScannedPayload(payload)
                    },
                    onTorchAvailabilityChanged: { available in
                        torchAvailable = available
                        if !available {
                            torchEnabled = false
                        }
                    },
                    onCameraFailure: { message in
                        cameraError = message
                    }
                )
                .ignoresSafeArea()

                if let cameraError {
                    unavailableView(
                        icon: "exclamationmark.triangle",
                        title: "相机初始化失败",
                        message: cameraError,
                        showSettingsButton: false
                    )
                } else {
                    scannerOverlay
                }
            } else if authorizationStatus == .notDetermined {
                VStack(spacing: 14) {
                    ProgressView()
                        .tint(.white)
                    Text("正在请求相机权限…")
                        .font(.subheadline)
                        .foregroundStyle(.white.opacity(0.9))
                }
            } else {
                unavailableView(
                    icon: "camera.fill",
                    title: "未获得相机访问权限",
                    message: "MailDock 需要使用相机扫描加密传输二维码。请在系统设置中开启相机权限后重试。",
                    showSettingsButton: true
                )
            }
        }
        .task {
            await ensureCameraPermission()
        }
    }

    private var scannerOverlay: some View {
        GeometryReader { geo in
            let reticleSide = min(min(geo.size.width, geo.size.height) * 0.56, 300)

            VStack(spacing: 0) {
                // Top controls bar
                HStack(spacing: 12) {
                    Button {
                        torchEnabled = false
                        onDismiss()
                    } label: {
                        Label("关闭", systemImage: "xmark")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 14)
                            .padding(.vertical, 8)
                            .background(.ultraThinMaterial, in: Capsule())
                    }
                    .buttonStyle(.plain)

                    Spacer()

                    Text("扫描加密传输二维码")
                        .font(.headline)
                        .foregroundStyle(.white)
                        .shadow(color: .black.opacity(0.45), radius: 4, y: 1)

                    Spacer()

                    if torchAvailable {
                        Button {
                            torchEnabled.toggle()
                        } label: {
                            Image(systemName: torchEnabled ? "flashlight.on.fill" : "flashlight.off.fill")
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(torchEnabled ? .yellow : .white)
                                .frame(width: 40, height: 40)
                                .background(.ultraThinMaterial, in: Circle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(torchEnabled ? "关闭闪光灯" : "开启闪光灯")
                    } else {
                        Color.clear
                            .frame(width: 40, height: 40)
                    }
                }
                .padding(.horizontal, 20)
                .padding(.top, 16)

                Spacer()

                // Scanning reticle
                ZStack {
                    RoundedRectangle(cornerRadius: 24, style: .continuous)
                        .strokeBorder(
                            isCompleted ? Color.green : Color.white.opacity(0.88),
                            lineWidth: isCompleted ? 3.5 : 2.5
                        )
                        .frame(width: reticleSide, height: reticleSide)
                        .shadow(color: .black.opacity(0.35), radius: 8)

                    if isCompleted {
                        Image(systemName: "checkmark.circle.fill")
                            .font(.system(size: 56))
                            .foregroundStyle(.green)
                            .transition(.scale.combined(with: .opacity))
                    }
                }

                Spacer()

                // Bottom multi-chunk progress HUD
                VStack(spacing: 10) {
                    if progress.totalCount > 0 {
                        HStack(spacing: 10) {
                            Image(systemName: progress.isComplete ? "checkmark.circle.fill" : "qrcode.viewfinder")
                                .foregroundStyle(progress.isComplete ? .green : .white)
                            Text(
                                progress.isComplete
                                    ? "已完成全部 \(progress.totalCount) 片扫描，正在返回导入…"
                                    : "已扫描 \(progress.scannedCount) / \(progress.totalCount) 片"
                            )
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(.white)
                            Spacer()
                            if !progress.isComplete {
                                Button("重置") {
                                    progress = collector.reset()
                                    statusBanner = nil
                                    statusIsError = false
                                }
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.white.opacity(0.9))
                                .padding(.horizontal, 10)
                                .padding(.vertical, 4)
                                .background(Color.white.opacity(0.18), in: Capsule())
                                .buttonStyle(.plain)
                            }
                        }

                        ProgressView(
                            value: Double(progress.scannedCount),
                            total: Double(max(progress.totalCount, 1))
                        )
                        .tint(progress.isComplete ? .green : .white)

                        if progress.totalCount <= 12 {
                            HStack(spacing: 6) {
                                ForEach(1...progress.totalCount, id: \.self) { index in
                                    let done = progress.scannedIndices.contains(index)
                                    Capsule()
                                        .fill(done ? Color.green : Color.white.opacity(0.28))
                                        .frame(height: 5)
                                }
                            }
                        }
                    } else {
                        Text("将导出设备上的 MailDock 二维码对准取景框，支持多片乱序扫描")
                            .font(.subheadline)
                            .foregroundStyle(.white.opacity(0.92))
                            .multilineTextAlignment(.center)
                    }

                    if let statusBanner {
                        Text(statusBanner)
                            .font(.caption.weight(.medium))
                            .foregroundStyle(statusIsError ? Color.orange : Color.white.opacity(0.85))
                            .lineLimit(2)
                    }
                }
                .padding(.horizontal, 18)
                .padding(.vertical, 14)
                .frame(maxWidth: 460)
                .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
                .overlay {
                    RoundedRectangle(cornerRadius: 18, style: .continuous)
                        .strokeBorder(Color.white.opacity(0.24), lineWidth: 0.75)
                }
                .padding(.horizontal, 20)
                .padding(.bottom, 28)
            }
        }
    }

    private func unavailableView(
        icon: String,
        title: String,
        message: String,
        showSettingsButton: Bool
    ) -> some View {
        VStack(spacing: 16) {
            Image(systemName: icon)
                .font(.system(size: 46))
                .foregroundStyle(.white.opacity(0.8))

            Text(title)
                .font(.title3.weight(.semibold))
                .foregroundStyle(.white)

            Text(message)
                .font(.callout)
                .foregroundStyle(.white.opacity(0.75))
                .multilineTextAlignment(.center)
                .frame(maxWidth: 380)

            HStack(spacing: 12) {
                if showSettingsButton {
                    Button("前往系统设置") {
                        if let url = URL(string: UIApplication.openSettingsURLString) {
                            openExternalURL(url)
                        }
                    }
                    .buttonStyle(.borderedProminent)
                }

                Button("返回导入页面") {
                    onDismiss()
                }
                .buttonStyle(.bordered)
                .tint(.white)
            }
            .padding(.top, 4)
        }
        .padding(32)
    }

    @MainActor
    private func ensureCameraPermission() async {
        isCameraAvailable = AVCaptureDevice.default(for: .video) != nil
        guard isCameraAvailable else { return }

        let current = AVCaptureDevice.authorizationStatus(for: .video)
        authorizationStatus = current
        if current == .notDetermined {
            let granted = await AVCaptureDevice.requestAccess(for: .video)
            authorizationStatus = granted ? .authorized : .denied
        }
    }

    private func handleScannedPayload(_ raw: String) {
        guard !isCompleted else { return }

        let result = collector.accept(raw)
        switch result {
        case .accepted(let updated):
            progress = updated
            statusBanner = nil
            statusIsError = false
            onScannedChunk(raw)
            triggerAcceptedFeedback(isComplete: updated.isComplete)
        case .resetAndAccepted(let updated):
            progress = updated
            statusBanner = "检测到新的传输批次，已重新开始收集分片"
            statusIsError = false
            onScannedChunk(raw)
            triggerAcceptedFeedback(isComplete: updated.isComplete)
        case .duplicate(let updated):
            progress = updated
        case .invalid(let reason, let updated):
            progress = updated
            let now = Date()
            if now.timeIntervalSince(lastInvalidFeedbackAt) >= 1.2 {
                lastInvalidFeedbackAt = now
                statusBanner = reason
                statusIsError = true
                let generator = UINotificationFeedbackGenerator()
                generator.notificationOccurred(.warning)
            }
        }
    }

    private func triggerAcceptedFeedback(isComplete: Bool) {
        if isComplete {
            isCompleted = true
            torchEnabled = false
            let generator = UINotificationFeedbackGenerator()
            generator.notificationOccurred(.success)
            Task { @MainActor in
                try? await Task.sleep(nanoseconds: 380_000_000)
                onDismiss()
            }
        } else {
            let generator = UIImpactFeedbackGenerator(style: .medium)
            generator.impactOccurred()
        }
    }
}

private struct IPadQRScannerCameraRepresentable: UIViewControllerRepresentable {
    let torchEnabled: Bool
    let isScanningActive: Bool
    let onCodeScanned: (String) -> Void
    let onTorchAvailabilityChanged: (Bool) -> Void
    let onCameraFailure: (String) -> Void

    func makeUIViewController(context: Context) -> IPadQRScannerViewController {
        let controller = IPadQRScannerViewController()
        controller.onCodeScanned = onCodeScanned
        controller.onTorchAvailabilityChanged = onTorchAvailabilityChanged
        controller.onCameraFailure = onCameraFailure
        controller.isScanningActive = isScanningActive
        return controller
    }

    func updateUIViewController(_ uiViewController: IPadQRScannerViewController, context: Context) {
        uiViewController.onCodeScanned = onCodeScanned
        uiViewController.onTorchAvailabilityChanged = onTorchAvailabilityChanged
        uiViewController.onCameraFailure = onCameraFailure
        uiViewController.isScanningActive = isScanningActive
        uiViewController.setTorch(enabled: torchEnabled)
    }

    static func dismantleUIViewController(_ uiViewController: IPadQRScannerViewController, coordinator: ()) {
        uiViewController.stopSession()
    }
}

private final class IPadQRCaptureSessionController: NSObject, AVCaptureMetadataOutputObjectsDelegate {
    let session = AVCaptureSession()

    private let sessionQueue = DispatchQueue(label: "com.maildock.ipad.qr.capture.session")
    private var videoDevice: AVCaptureDevice?
    private var isConfigured = false

    private let stateLock = NSLock()
    private var scanningActive = true

    var onCodeScanned: ((String) -> Void)?
    var onTorchAvailabilityChanged: ((Bool) -> Void)?
    var onCameraFailure: ((String) -> Void)?
    var onSessionStarted: (() -> Void)?

    func setScanningActive(_ active: Bool) {
        stateLock.lock()
        scanningActive = active
        stateLock.unlock()
    }

    private func isCurrentlyScanning() -> Bool {
        stateLock.lock()
        let active = scanningActive
        stateLock.unlock()
        return active
    }

    func configureAndStart() {
        sessionQueue.async { [weak self] in
            guard let self else { return }
            guard let device = AVCaptureDevice.default(for: .video) else {
                DispatchQueue.main.async {
                    self.onTorchAvailabilityChanged?(false)
                    self.onCameraFailure?("未检测到可用的摄像头设备。")
                }
                return
            }

            self.videoDevice = device
            let hasTorch = device.hasTorch

            self.session.beginConfiguration()
            self.session.sessionPreset = .high

            do {
                let input = try AVCaptureDeviceInput(device: device)
                guard self.session.canAddInput(input) else {
                    self.session.commitConfiguration()
                    DispatchQueue.main.async {
                        self.onCameraFailure?("无法添加相机视频输入。")
                    }
                    return
                }
                self.session.addInput(input)

                let metadataOutput = AVCaptureMetadataOutput()
                guard self.session.canAddOutput(metadataOutput) else {
                    self.session.commitConfiguration()
                    DispatchQueue.main.async {
                        self.onCameraFailure?("无法初始化二维码识别输出。")
                    }
                    return
                }
                self.session.addOutput(metadataOutput)
                metadataOutput.setMetadataObjectsDelegate(self, queue: DispatchQueue.main)
                if metadataOutput.availableMetadataObjectTypes.contains(.qr) {
                    metadataOutput.metadataObjectTypes = [.qr]
                }

                self.session.commitConfiguration()
                self.isConfigured = true
                self.session.startRunning()

                DispatchQueue.main.async {
                    self.onTorchAvailabilityChanged?(hasTorch)
                    self.onSessionStarted?()
                }
            } catch {
                self.session.commitConfiguration()
                DispatchQueue.main.async {
                    self.onTorchAvailabilityChanged?(false)
                    self.onCameraFailure?("打开相机失败：\(error.localizedDescription)")
                }
            }
        }
    }

    func startIfConfigured() {
        sessionQueue.async { [weak self] in
            guard let self, self.isConfigured, !self.session.isRunning else { return }
            self.session.startRunning()
        }
    }

    func stop() {
        sessionQueue.async { [weak self] in
            guard let self else { return }
            if self.session.isRunning {
                self.session.stopRunning()
            }
        }
    }

    func setTorch(enabled: Bool) {
        sessionQueue.async { [weak self] in
            guard let self, let device = self.videoDevice, device.hasTorch, device.isTorchAvailable else {
                return
            }
            let desired: AVCaptureDevice.TorchMode = enabled ? .on : .off
            guard device.torchMode != desired else { return }
            do {
                try device.lockForConfiguration()
                device.torchMode = desired
                device.unlockForConfiguration()
            } catch {
                // Ignore transient torch lock errors.
            }
        }
    }

    func metadataOutput(
        _ output: AVCaptureMetadataOutput,
        didOutput metadataObjects: [AVMetadataObject],
        from connection: AVCaptureConnection
    ) {
        guard isCurrentlyScanning() else { return }
        for object in metadataObjects {
            guard let readable = object as? AVMetadataMachineReadableCodeObject,
                  readable.type == .qr,
                  let value = readable.stringValue,
                  !value.isEmpty else {
                continue
            }
            onCodeScanned?(value)
        }
    }
}

private final class IPadQRScannerViewController: UIViewController {
    var onCodeScanned: ((String) -> Void)? {
        didSet { captureController.onCodeScanned = onCodeScanned }
    }
    var onTorchAvailabilityChanged: ((Bool) -> Void)? {
        didSet { captureController.onTorchAvailabilityChanged = onTorchAvailabilityChanged }
    }
    var onCameraFailure: ((String) -> Void)? {
        didSet { captureController.onCameraFailure = onCameraFailure }
    }
    var isScanningActive: Bool = true {
        didSet { captureController.setScanningActive(isScanningActive) }
    }

    private let captureController = IPadQRCaptureSessionController()
    private var previewLayer: AVCaptureVideoPreviewLayer?

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black

        let layer = AVCaptureVideoPreviewLayer(session: captureController.session)
        layer.videoGravity = .resizeAspectFill
        layer.frame = view.bounds
        view.layer.addSublayer(layer)
        previewLayer = layer

        captureController.onCodeScanned = onCodeScanned
        captureController.onTorchAvailabilityChanged = onTorchAvailabilityChanged
        captureController.onCameraFailure = onCameraFailure
        captureController.setScanningActive(isScanningActive)
        captureController.onSessionStarted = { [weak self] in
            self?.updatePreviewOrientation()
        }
        captureController.configureAndStart()
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        updatePreviewOrientation()
        captureController.startIfConfigured()
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        setTorch(enabled: false)
        stopSession()
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        updatePreviewOrientation()
    }

    override func viewWillTransition(
        to size: CGSize,
        with coordinator: UIViewControllerTransitionCoordinator
    ) {
        super.viewWillTransition(to: size, with: coordinator)
        coordinator.animate(
            alongsideTransition: { _ in
                self.updatePreviewOrientation()
            },
            completion: { _ in
                self.updatePreviewOrientation()
            }
        )
    }

    func setTorch(enabled: Bool) {
        captureController.setTorch(enabled: enabled)
    }

    func stopSession() {
        captureController.stop()
    }

    private func updatePreviewOrientation() {
        guard let previewLayer else { return }
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        previewLayer.frame = view.bounds
        CATransaction.commit()

        guard let connection = previewLayer.connection else { return }
        let angle = Self.videoRotationAngle(for: view.window?.windowScene?.interfaceOrientation)
        if connection.isVideoRotationAngleSupported(angle) {
            connection.videoRotationAngle = angle
        }
    }

    private static func videoRotationAngle(for orientation: UIInterfaceOrientation?) -> CGFloat {
        switch orientation {
        case .portrait:
            return 90
        case .portraitUpsideDown:
            return 270
        case .landscapeRight:
            return 0
        case .landscapeLeft:
            return 180
        default:
            return 90
        }
    }
}
