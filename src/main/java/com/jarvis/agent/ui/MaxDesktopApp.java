package com.jarvis.agent.ui;

import java.io.IOException;
import java.awt.SystemTray;
import java.awt.TrayIcon;
import java.awt.PopupMenu;
import java.awt.MenuItem;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.EventQueue;
import java.awt.image.BufferedImage;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

import com.jarvis.agent.core.AgentLoop;
import com.jarvis.agent.ui.MaxController.State;

import javafx.animation.Animation;
import javafx.animation.Interpolator;
import javafx.animation.KeyFrame;
import javafx.animation.RotateTransition;
import javafx.animation.ScaleTransition;
import javafx.animation.Timeline;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.Rectangle2D;
import javafx.scene.Cursor;
import javafx.scene.Group;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.effect.DropShadow;
import javafx.scene.effect.Glow;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.paint.CycleMethod;
import javafx.scene.paint.RadialGradient;
import javafx.scene.paint.Stop;
import javafx.scene.shape.Arc;
import javafx.scene.shape.ArcType;
import javafx.scene.shape.Circle;
import javafx.scene.shape.Line;
import javafx.scene.shape.Rectangle;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.StageStyle;
import javafx.util.Duration;

public class MaxDesktopApp extends Application {

    private static final String GOLD = "#FFD54A";
    private static final String BACKGROUND = "#080B10";

    private static final double RESIZE_MARGIN = 7;

    private static final Path LOCK_FILE = Path.of(
            System.getProperty("user.home"),
            ".max",
            "max_instance.lock"
    );

    private State currentState = State.STOPPED;

    private MaxController controller;
    private Stage primaryStage;

    private Label statusLabel;
    private Label instructionLabel;
    private Label onlineLabel;

    private TextArea conversationArea;
    private TextField messageInput;

    private Button sendButton;
    private Button maximizeButton;

    private Circle core;
    private Circle aura;

    private RotateTransition outerRotation;
    private RotateTransition innerRotation;
    private ScaleTransition pulseAnimation;

    private Timeline waveformAnimation;

    private final List<Rectangle> waveformBars =
            new ArrayList<>();

    private final List<Animation> animations =
            new ArrayList<>();

    private double waveformPhase = 0;

    private volatile boolean shuttingDown = false;

    private volatile TrayIcon trayIcon;

    private boolean firstWindowDisplay = true;
    private boolean shutdownWaitInProgress = false;

    private double dragX;
    private double dragY;

    private double resizeStartX;
    private double resizeStartY;

    private double initialX;
    private double initialY;

    private double initialWidth;
    private double initialHeight;

    private Cursor resizeCursor = Cursor.DEFAULT;

    private boolean resizing = false;
    private boolean maximized = false;

    private double restoreX;
    private double restoreY;
    private double restoreWidth;
    private double restoreHeight;

    // ==========================================
    // APPLICATION STARTUP
    // ==========================================

    @Override
    public void start(Stage stage) {

        primaryStage = stage;

        Platform.setImplicitExit(false);

        stage.initStyle(StageStyle.UNDECORATED);
        stage.setTitle("Max AI Assistant");

        BorderPane root = new BorderPane();

        root.setStyle(
                "-fx-background-color: " + BACKGROUND + ";" +
                "-fx-border-color: #594B20;" +
                "-fx-border-width: 1;"
        );

        root.setTop(createTitleBar(stage));
        root.setCenter(createMainInterface());
        root.setBottom(createBottomPanel());

        Rectangle2D screenBounds =
                Screen.getPrimary().getVisualBounds();

        double windowWidth = Math.min(
                1050,
                screenBounds.getWidth() * 0.90
        );

        double windowHeight = Math.min(
                780,
                screenBounds.getHeight() * 0.88
        );

        Scene scene = new Scene(
                root,
                windowWidth,
                windowHeight
        );

        stage.setScene(scene);

        stage.setMinWidth(Math.min(650, windowWidth));
        stage.setMinHeight(Math.min(500, windowHeight));

        stage.setResizable(true);

        installResizeHandlers(scene, stage);

        stage.iconifiedProperty().addListener(
                (observable, oldValue, minimized) ->
                        updateAnimationVisibility()
        );

        stage.showingProperty().addListener(
                (observable, oldValue, showing) ->
                        updateAnimationVisibility()
        );

        stage.setOnCloseRequest(event -> {

            event.consume();

            hideMaxWindow();
        });

        updateState(State.STOPPED);

        pauseAnimations();

        initializeBackend();
    }

    // ==========================================
    // REAL BACKEND INITIALIZATION
    // ==========================================

    private void initializeBackend() {

        controller = new MaxController(
                this::handleBackendState,
                this::appendConversation
        );

        onlineLabel.setText("CONNECTING");

        instructionLabel.setText(
                "Initializing Max AI engine..."
        );

        appendConversation(
                "SYSTEM: Connecting to Max AI engine..."
        );

        controller.startBackend(
                this::runBackendWithInstanceLock
        );
    }

    // ==========================================
    // SHARED SINGLE-INSTANCE PROTECTION
    // ==========================================

    private void runBackendWithInstanceLock() {

        try {

            Files.createDirectories(
                    LOCK_FILE.getParent()
            );

            try (FileChannel channel = FileChannel.open(
                    LOCK_FILE,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.WRITE
            )) {

                FileLock lock;

                try {

                    lock = channel.tryLock();

                } catch (OverlappingFileLockException e) {

                    lock = null;
                }

                if (lock == null) {

                    controller.publishState(State.ERROR);

                    controller.publishMessage(
                            "SYSTEM: Another Max instance "
                            + "is already running."
                    );

                    controller.publishMessage(
                            "SYSTEM: Close the existing "
                            + "console or desktop instance "
                            + "before restarting Max."
                    );

                    return;
                }

                try (FileLock instanceLock = lock) {

                    if (!controller.isRunning()) {
                        return;
                    }

                    controller.publishMessage(
                            "SYSTEM: Instance lock acquired."
                    );

                    Platform.runLater(() -> {

                        if (!shuttingDown
                                && controller.isRunning()
                                && trayIcon == null) {

                            installSystemTray();
                        }
                    });

                    AgentLoop agentLoop =
                            new AgentLoop(controller);

                    if (!controller.registerAgentLoop(agentLoop)) {

                        agentLoop.requestShutdown();

                        return;
                    }

                    try {

                        agentLoop.start();

                    } finally {

                        controller.unregisterAgentLoop(agentLoop);
                    }
                }
            }

        } catch (IOException e) {

            controller.publishState(State.ERROR);

            controller.publishMessage(
                    "SYSTEM: Unable to manage "
                    + "the Max instance lock."
            );

        } catch (Exception e) {

            controller.publishState(State.ERROR);

            controller.publishMessage(
                    "SYSTEM: Backend initialization failed: "
                    + e.getClass().getSimpleName()
            );
        }
    }

    // ==========================================
    // BACKEND STATE CALLBACK
    // ==========================================

    private void handleBackendState(State state) {

        if (shuttingDown) {
            return;
        }

        State previousState = currentState;

        updateState(state);

        if (state == State.SLEEPING) {

            if (trayIcon != null) {

                hideMaxWindow();

            } else {

                showMaxWindow();
            }

        } else if (previousState == State.SLEEPING
                && state == State.LISTENING) {

            showMaxWindow();

        } else if (state == State.ERROR
                || state == State.STOPPED) {

            showMaxWindow();
        }
    }

    // ==========================================
    // CUSTOM BLACK AND GOLD TITLE BAR
    // ==========================================

    private HBox createTitleBar(Stage stage) {

        Circle logoOuter = new Circle(10);

        logoOuter.setFill(Color.TRANSPARENT);
        logoOuter.setStroke(Color.web(GOLD));
        logoOuter.setStrokeWidth(1.3);

        Circle logoInner = new Circle(4);

        logoInner.setFill(Color.web(GOLD));

        logoInner.setEffect(
                new DropShadow(9, Color.GOLD)
        );

        StackPane logo = new StackPane(
                logoOuter,
                logoInner
        );

        logo.setMinSize(28, 28);

        Label title = new Label(
                "MAX AI ASSISTANT"
        );

        title.setStyle(
                "-fx-text-fill: " + GOLD + ";" +
                "-fx-font-size: 15px;" +
                "-fx-font-weight: bold;"
        );

        Label version = new Label(
                "DESKTOP EDITION"
        );

        version.setStyle(
                "-fx-text-fill: #8D8050;" +
                "-fx-font-size: 9px;"
        );

        VBox branding = new VBox(
                3,
                title,
                version
        );

        Region spacer = new Region();

        HBox.setHgrow(
                spacer,
                Priority.ALWAYS
        );

        onlineLabel = new Label(
                "CONNECTING"
        );

        onlineLabel.setStyle(
                "-fx-text-fill: #65D99A;" +
                "-fx-font-size: 10px;"
        );

        HBox dragArea = new HBox(
                10,
                logo,
                branding,
                spacer,
                onlineLabel
        );

        dragArea.setAlignment(Pos.CENTER_LEFT);

        dragArea.setPadding(
                new Insets(0, 12, 0, 0)
        );

        HBox.setHgrow(
                dragArea,
                Priority.ALWAYS
        );

        Button minimizeButton =
                createWindowButton("MINIMIZE");

        maximizeButton =
                createWindowButton("MAXIMIZE");

        Button closeButton =
                createWindowButton("CLOSE");

        minimizeButton.setOnAction(
                event -> stage.setIconified(true)
        );

        maximizeButton.setOnAction(
                event -> toggleMaximize(stage)
        );

        closeButton.setOnAction(
                event -> hideMaxWindow()
        );

        closeButton.setTooltip(
                new Tooltip("Hide to system tray")
        );

        HBox windowControls = new HBox(
                4,
                minimizeButton,
                maximizeButton,
                closeButton
        );

        windowControls.setAlignment(Pos.CENTER);

        HBox titleBar = new HBox(
                10,
                dragArea,
                windowControls
        );

        titleBar.setAlignment(Pos.CENTER_LEFT);

        titleBar.setPadding(
                new Insets(10, 14, 10, 16)
        );

        titleBar.setStyle(
                "-fx-background-color: " + BACKGROUND + ";" +
                "-fx-border-color: transparent transparent "
                + "#302A18 transparent;"
        );

        dragArea.setOnMousePressed(event -> {

            if (resizing) {
                return;
            }

            dragX = event.getScreenX() - stage.getX();
            dragY = event.getScreenY() - stage.getY();
        });

        dragArea.setOnMouseDragged(event -> {

            if (maximized || resizing) {
                return;
            }

            stage.setX(event.getScreenX() - dragX);
            stage.setY(event.getScreenY() - dragY);
        });

        dragArea.setOnMouseClicked(event -> {

            if (event.getClickCount() == 2) {

                toggleMaximize(stage);
            }
        });

        return titleBar;
    }

    private Button createWindowButton(String type) {

        Button button = new Button();

        button.setGraphic(
                createWindowIcon(type)
        );

        button.setMinSize(38, 32);
        button.setPrefSize(38, 32);
        button.setMaxSize(38, 32);

        button.setFocusTraversable(false);
        button.setAccessibleText(type);

        button.setTooltip(
                new Tooltip(type)
        );

        String normalStyle =
                "-fx-background-color: transparent;" +
                "-fx-background-radius: 4;" +
                "-fx-padding: 0;" +
                "-fx-cursor: hand;";

        String hoverStyle =
                "-fx-background-color: #302819;" +
                "-fx-background-radius: 4;" +
                "-fx-padding: 0;" +
                "-fx-cursor: hand;";

        button.setStyle(normalStyle);

        button.setOnMouseEntered(
                event -> button.setStyle(hoverStyle)
        );

        button.setOnMouseExited(
                event -> button.setStyle(normalStyle)
        );

        return button;
    }

    private StackPane createWindowIcon(String type) {

        StackPane icon = new StackPane();

        icon.setMinSize(18, 18);
        icon.setPrefSize(18, 18);
        icon.setMaxSize(18, 18);

        Color gold = Color.web(GOLD);

        switch (type) {

            case "MINIMIZE":

                Line minimizeLine =
                        new Line(0, 0, 12, 0);

                minimizeLine.setStroke(gold);
                minimizeLine.setStrokeWidth(1.8);

                icon.getChildren().add(minimizeLine);

                break;

            case "MAXIMIZE":

                Rectangle maximizeShape =
                        new Rectangle(12, 12);

                maximizeShape.setFill(Color.TRANSPARENT);
                maximizeShape.setStroke(gold);
                maximizeShape.setStrokeWidth(1.5);

                icon.getChildren().add(maximizeShape);

                break;

            case "RESTORE":

                Rectangle back =
                        new Rectangle(10, 10);

                back.setFill(Color.web(BACKGROUND));
                back.setStroke(gold);
                back.setStrokeWidth(1.3);

                back.setTranslateX(2);
                back.setTranslateY(-2);

                Rectangle front =
                        new Rectangle(10, 10);

                front.setFill(Color.web(BACKGROUND));
                front.setStroke(gold);
                front.setStrokeWidth(1.3);

                front.setTranslateX(-2);
                front.setTranslateY(2);

                icon.getChildren().addAll(
                        back,
                        front
                );

                break;

            case "CLOSE":

                Line firstLine =
                        new Line(0, 0, 12, 12);

                Line secondLine =
                        new Line(0, 12, 12, 0);

                firstLine.setStroke(gold);
                secondLine.setStroke(gold);

                firstLine.setStrokeWidth(1.8);
                secondLine.setStrokeWidth(1.8);

                Group closeIcon = new Group(
                        firstLine,
                        secondLine
                );

                icon.getChildren().add(closeIcon);

                break;
        }

        icon.setMouseTransparent(true);

        return icon;
    }

    // ==========================================
    // MAXIMIZE AND RESTORE
    // ==========================================

    private void toggleMaximize(Stage stage) {

        if (!maximized) {

            restoreX = stage.getX();
            restoreY = stage.getY();

            restoreWidth = stage.getWidth();
            restoreHeight = stage.getHeight();

            List<Screen> screens =
                    Screen.getScreensForRectangle(
                            stage.getX(),
                            stage.getY(),
                            stage.getWidth(),
                            stage.getHeight()
                    );

            Screen currentScreen = screens.isEmpty()
                    ? Screen.getPrimary()
                    : screens.get(0);

            Rectangle2D bounds =
                    currentScreen.getVisualBounds();

            maximized = true;

            stage.setX(bounds.getMinX());
            stage.setY(bounds.getMinY());

            stage.setWidth(bounds.getWidth());
            stage.setHeight(bounds.getHeight());

            maximizeButton.setGraphic(
                    createWindowIcon("RESTORE")
            );

            maximizeButton.setTooltip(
                    new Tooltip("Restore")
            );

            maximizeButton.setAccessibleText("Restore");

        } else {

            maximized = false;

            stage.setX(restoreX);
            stage.setY(restoreY);

            stage.setWidth(restoreWidth);
            stage.setHeight(restoreHeight);

            maximizeButton.setGraphic(
                    createWindowIcon("MAXIMIZE")
            );

            maximizeButton.setTooltip(
                    new Tooltip("Maximize")
            );

            maximizeButton.setAccessibleText("Maximize");
        }

        stage.getScene().setCursor(Cursor.DEFAULT);
    }

    // ==========================================
    // CUSTOM WINDOW RESIZING
    // ==========================================

    private void installResizeHandlers(
            Scene scene,
            Stage stage
    ) {

        scene.addEventFilter(
                MouseEvent.MOUSE_MOVED,
                event -> {

                    if (maximized || resizing) {
                        return;
                    }

                    resizeCursor = detectResizeCursor(
                            event.getSceneX(),
                            event.getSceneY(),
                            scene.getWidth(),
                            scene.getHeight()
                    );

                    scene.setCursor(resizeCursor);
                }
        );

        scene.addEventFilter(
                MouseEvent.MOUSE_PRESSED,
                event -> {

                    if (maximized
                            || !event.isPrimaryButtonDown()) {
                        return;
                    }

                    resizeCursor = detectResizeCursor(
                            event.getSceneX(),
                            event.getSceneY(),
                            scene.getWidth(),
                            scene.getHeight()
                    );

                    if (resizeCursor == Cursor.DEFAULT) {
                        return;
                    }

                    resizing = true;

                    resizeStartX = event.getScreenX();
                    resizeStartY = event.getScreenY();

                    initialX = stage.getX();
                    initialY = stage.getY();

                    initialWidth = stage.getWidth();
                    initialHeight = stage.getHeight();

                    event.consume();
                }
        );

        scene.addEventFilter(
                MouseEvent.MOUSE_DRAGGED,
                event -> {

                    if (!resizing || maximized) {
                        return;
                    }

                    double deltaX =
                            event.getScreenX() - resizeStartX;

                    double deltaY =
                            event.getScreenY() - resizeStartY;

                    boolean east =
                            resizeCursor == Cursor.E_RESIZE ||
                            resizeCursor == Cursor.NE_RESIZE ||
                            resizeCursor == Cursor.SE_RESIZE;

                    boolean west =
                            resizeCursor == Cursor.W_RESIZE ||
                            resizeCursor == Cursor.NW_RESIZE ||
                            resizeCursor == Cursor.SW_RESIZE;

                    boolean north =
                            resizeCursor == Cursor.N_RESIZE ||
                            resizeCursor == Cursor.NE_RESIZE ||
                            resizeCursor == Cursor.NW_RESIZE;

                    boolean south =
                            resizeCursor == Cursor.S_RESIZE ||
                            resizeCursor == Cursor.SE_RESIZE ||
                            resizeCursor == Cursor.SW_RESIZE;

                    if (east) {

                        stage.setWidth(
                                Math.max(
                                        stage.getMinWidth(),
                                        initialWidth + deltaX
                                )
                        );
                    }

                    if (west) {

                        double width = Math.max(
                                stage.getMinWidth(),
                                initialWidth - deltaX
                        );

                        stage.setWidth(width);

                        stage.setX(
                                initialX + initialWidth - width
                        );
                    }

                    if (south) {

                        stage.setHeight(
                                Math.max(
                                        stage.getMinHeight(),
                                        initialHeight + deltaY
                                )
                        );
                    }

                    if (north) {

                        double height = Math.max(
                                stage.getMinHeight(),
                                initialHeight - deltaY
                        );

                        stage.setHeight(height);

                        stage.setY(
                                initialY + initialHeight - height
                        );
                    }

                    event.consume();
                }
        );

        scene.addEventFilter(
                MouseEvent.MOUSE_RELEASED,
                event -> {

                    if (resizing) {

                        resizing = false;

                        resizeCursor = Cursor.DEFAULT;

                        scene.setCursor(Cursor.DEFAULT);

                        event.consume();
                    }
                }
        );
    }

    private Cursor detectResizeCursor(
            double x,
            double y,
            double width,
            double height
    ) {

        boolean left = x <= RESIZE_MARGIN;
        boolean right = x >= width - RESIZE_MARGIN;

        boolean top = y <= RESIZE_MARGIN;
        boolean bottom = y >= height - RESIZE_MARGIN;

        if (top && left) {
            return Cursor.NW_RESIZE;
        }

        if (top && right) {
            return Cursor.NE_RESIZE;
        }

        if (bottom && left) {
            return Cursor.SW_RESIZE;
        }

        if (bottom && right) {
            return Cursor.SE_RESIZE;
        }

        if (left) {
            return Cursor.W_RESIZE;
        }

        if (right) {
            return Cursor.E_RESIZE;
        }

        if (top) {
            return Cursor.N_RESIZE;
        }

        if (bottom) {
            return Cursor.S_RESIZE;
        }

        return Cursor.DEFAULT;
    }

    // ==========================================
    // MAIN MAX INTERFACE
    // ==========================================

    private VBox createMainInterface() {

        StackPane orb = createOrb();

        VBox.setVgrow(
                orb,
                Priority.ALWAYS
        );

        Label maxLabel = new Label("M A X");

        maxLabel.setStyle(
                "-fx-text-fill: " + GOLD + ";" +
                "-fx-font-size: 34px;" +
                "-fx-font-weight: bold;"
        );

        maxLabel.setEffect(new Glow(0.5));

        Label subtitle = new Label(
                "PERSONAL ARTIFICIAL INTELLIGENCE"
        );

        subtitle.setStyle(
                "-fx-text-fill: #A39767;" +
                "-fx-font-size: 10px;"
        );

        statusLabel = new Label("STARTING");

        statusLabel.setStyle(
                "-fx-text-fill: " + GOLD + ";" +
                "-fx-font-size: 13px;" +
                "-fx-font-weight: bold;"
        );

        HBox waveform = createWaveform();

        instructionLabel = new Label(
                "Initializing Max AI engine..."
        );

        instructionLabel.setStyle(
                "-fx-text-fill: #888888;" +
                "-fx-font-size: 11px;"
        );

        VBox interfaceBox = new VBox(
                6,
                orb,
                maxLabel,
                subtitle,
                statusLabel,
                waveform,
                instructionLabel
        );

        interfaceBox.setAlignment(Pos.CENTER);

        interfaceBox.setPadding(
                new Insets(8, 15, 8, 15)
        );

        interfaceBox.setMinHeight(0);

        return interfaceBox;
    }

    // ==========================================
    // GOLDEN AI ORB
    // ==========================================

    private StackPane createOrb() {

        StackPane orbContainer =
                new StackPane();

        orbContainer.setMinSize(0, 0);
        orbContainer.setPrefSize(280, 280);

        Circle outerRing = createRing(
                130,
                "#554820",
                1
        );

        outerRing.getStrokeDashArray()
                .addAll(2.0, 7.0);

        Circle middleRing = createRing(
                108,
                "#776126",
                1
        );

        Circle innerRing = createRing(
                85,
                "#C7A73A",
                1.2
        );

        Arc outerArc = createArc(
                118,
                30,
                230,
                GOLD,
                2.5
        );

        outerArc.setEffect(
                new DropShadow(15, Color.GOLD)
        );

        Arc innerArc = createArc(
                96,
                160,
                130,
                "#C9A83D",
                1.5
        );

        Group outerRotatingGroup =
                createCenteredRotationGroup(
                        outerArc,
                        130
                );

        Group innerRotatingGroup =
                createCenteredRotationGroup(
                        innerArc,
                        130
                );

        aura = new Circle(75);

        aura.setFill(
                new RadialGradient(
                        0,
                        0,
                        0.5,
                        0.5,
                        0.5,
                        true,
                        CycleMethod.NO_CYCLE,
                        new Stop(
                                0,
                                Color.web("#FFFBD0")
                        ),
                        new Stop(
                                0.2,
                                Color.web(GOLD)
                        ),
                        new Stop(
                                0.5,
                                Color.web("#C9A227", 0.45)
                        ),
                        new Stop(
                                1,
                                Color.TRANSPARENT
                        )
                )
        );

        core = new Circle(23);

        core.setFill(
                Color.web("#FFF7C2")
        );

        core.setEffect(
                new DropShadow(35, Color.GOLD)
        );

        Group orb = new Group();

        Rectangle alignmentBounds =
                new Rectangle(
                        -140,
                        -140,
                        280,
                        280
                );

        alignmentBounds.setFill(
                Color.TRANSPARENT
        );

        orb.getChildren().addAll(
                alignmentBounds,
                outerRing,
                middleRing,
                innerRing,
                outerRotatingGroup,
                innerRotatingGroup,
                aura,
                core
        );

        for (int i = 0; i < 24; i++) {

            double angle =
                    Math.toRadians(i * 15);

            double startRadius = 124;
            double endRadius = 129;

            Line tick = new Line(
                    Math.cos(angle) * startRadius,
                    Math.sin(angle) * startRadius,
                    Math.cos(angle) * endRadius,
                    Math.sin(angle) * endRadius
            );

            tick.setStroke(
                    Color.web("#8C7737")
            );

            tick.setStrokeWidth(0.7);

            orb.getChildren().add(tick);
        }

        Group scaledOrb = new Group(orb);

        orbContainer.getChildren()
                .add(scaledOrb);

        orbContainer.widthProperty().addListener(
                (observable, oldValue, newValue) ->
                        resizeOrb(orbContainer, orb)
        );

        orbContainer.heightProperty().addListener(
                (observable, oldValue, newValue) ->
                        resizeOrb(orbContainer, orb)
        );

        outerRotation = new RotateTransition(
                Duration.seconds(20),
                outerRotatingGroup
        );

        outerRotation.setByAngle(360);

        outerRotation.setInterpolator(
                Interpolator.LINEAR
        );

        outerRotation.setCycleCount(
                Animation.INDEFINITE
        );

        innerRotation = new RotateTransition(
                Duration.seconds(28),
                innerRotatingGroup
        );

        innerRotation.setByAngle(-360);

        innerRotation.setInterpolator(
                Interpolator.LINEAR
        );

        innerRotation.setCycleCount(
                Animation.INDEFINITE
        );

        pulseAnimation = new ScaleTransition(
                Duration.seconds(2.5),
                aura
        );

        pulseAnimation.setFromX(0.90);
        pulseAnimation.setFromY(0.90);

        pulseAnimation.setToX(1.10);
        pulseAnimation.setToY(1.10);

        pulseAnimation.setAutoReverse(true);

        pulseAnimation.setCycleCount(
                Animation.INDEFINITE
        );

        animations.add(outerRotation);
        animations.add(innerRotation);
        animations.add(pulseAnimation);

        outerRotation.play();
        innerRotation.play();
        pulseAnimation.play();

        return orbContainer;
    }

    private Circle createRing(
            double radius,
            String color,
            double strokeWidth
    ) {

        Circle ring = new Circle(
                0,
                0,
                radius
        );

        ring.setFill(Color.TRANSPARENT);
        ring.setStroke(Color.web(color));
        ring.setStrokeWidth(strokeWidth);

        return ring;
    }

    private Arc createArc(
            double radius,
            double startAngle,
            double length,
            String color,
            double strokeWidth
    ) {

        Arc arc = new Arc(
                0,
                0,
                radius,
                radius,
                startAngle,
                length
        );

        arc.setType(ArcType.OPEN);
        arc.setFill(Color.TRANSPARENT);
        arc.setStroke(Color.web(color));
        arc.setStrokeWidth(strokeWidth);

        return arc;
    }

    private Group createCenteredRotationGroup(
            Arc arc,
            double radius
    ) {

        Circle rotationBounds =
                new Circle(0, 0, radius);

        rotationBounds.setFill(
                Color.TRANSPARENT
        );

        return new Group(
                rotationBounds,
                arc
        );
    }

    private void resizeOrb(
            StackPane container,
            Group orb
    ) {

        double availableSize = Math.min(
                container.getWidth(),
                container.getHeight()
        );

        if (availableSize <= 0) {
            return;
        }

        double scale = Math.min(
                1.15,
                availableSize / 300.0
        );

        orb.setScaleX(scale);
        orb.setScaleY(scale);
    }

    // ==========================================
    // STATE-DRIVEN WAVEFORM
    // ==========================================

    private HBox createWaveform() {

        HBox waveform = new HBox(4);

        waveform.setAlignment(Pos.CENTER);

        waveform.setMinHeight(34);
        waveform.setPrefHeight(34);
        waveform.setMaxHeight(34);

        for (int i = 0; i < 35; i++) {

            Rectangle bar =
                    new Rectangle(3, 4);

            bar.setArcWidth(3);
            bar.setArcHeight(3);

            bar.setFill(
                    Color.web(GOLD)
            );

            waveformBars.add(bar);

            StackPane barContainer =
                    new StackPane(bar);

            barContainer.setMinSize(3, 32);
            barContainer.setPrefSize(3, 32);
            barContainer.setMaxSize(3, 32);

            waveform.getChildren()
                    .add(barContainer);
        }

        waveformAnimation = new Timeline(
                new KeyFrame(
                        Duration.millis(100),
                        event -> updateWaveform()
                )
        );

        waveformAnimation.setCycleCount(
                Animation.INDEFINITE
        );

        animations.add(waveformAnimation);

        waveformAnimation.play();

        return waveform;
    }

    private void updateWaveform() {

        waveformPhase += 0.35;

        for (int i = 0;
                i < waveformBars.size();
                i++) {

            Rectangle bar =
                    waveformBars.get(i);

            double height;

            switch (currentState) {

                case SLEEPING:

                    height = 4 +
                            Math.abs(
                                    Math.sin(
                                            waveformPhase * 0.3
                                            + i * 0.2
                                    )
                            ) * 2;

                    bar.setOpacity(0.45);

                    break;

                case LISTENING:

                    height = 5 +
                            Math.abs(
                                    Math.sin(
                                            waveformPhase
                                            + i * 0.65
                                    )
                            ) * 22;

                    bar.setOpacity(0.90);

                    break;

                case THINKING:

                    height = 5 +
                            Math.abs(
                                    Math.sin(
                                            waveformPhase
                                            - i * 0.4
                                    )
                            ) * 16;

                    bar.setOpacity(0.85);

                    break;

                case SPEAKING:

                    height = 6 +
                            Math.abs(
                                    Math.sin(
                                            waveformPhase * 1.5
                                            + i * 0.9
                                    )
                            ) * 24;

                    bar.setOpacity(1.0);

                    break;

                case KEYBOARD:

                    height = 4 +
                            Math.abs(
                                    Math.sin(
                                            waveformPhase * 0.5
                                            + i * 0.4
                                    )
                            ) * 5;

                    bar.setOpacity(0.65);

                    break;

                case ERROR:
                case STOPPED:
                default:

                    height = 3;

                    bar.setOpacity(0.25);

                    break;
            }

            bar.setHeight(height);
        }
    }

    // ==========================================
    // CONVERSATION AND KEYBOARD INPUT
    // ==========================================

    private VBox createBottomPanel() {

        Label conversationTitle =
                new Label("CONVERSATION LOG");

        conversationTitle.setStyle(
                "-fx-text-fill: #A99755;" +
                "-fx-font-size: 10px;" +
                "-fx-font-weight: bold;"
        );

        conversationArea = new TextArea();

        conversationArea.setEditable(false);
        conversationArea.setWrapText(true);

        conversationArea.setMinHeight(65);
        conversationArea.setPrefHeight(90);
        conversationArea.setMaxHeight(140);

        conversationArea.setStyle(
                "-fx-control-inner-background: #10151C;" +
                "-fx-text-fill: #D5D5D5;" +
                "-fx-font-family: 'Segoe UI';" +
                "-fx-font-size: 12px;" +
                "-fx-background-color: #10151C;" +
                "-fx-border-color: #302A18;"
        );

        conversationArea.setText(
                "SYSTEM: Max desktop interface initialized.\n"
        );

        messageInput = new TextField();

        messageInput.setPromptText(
                "Say Max, then Keyboard mode..."
        );

        messageInput.setStyle(
                "-fx-background-color: #141922;" +
                "-fx-text-fill: white;" +
                "-fx-prompt-text-fill: #777777;" +
                "-fx-border-color: #40361C;" +
                "-fx-padding: 10px;" +
                "-fx-font-size: 13px;"
        );

        HBox.setHgrow(
                messageInput,
                Priority.ALWAYS
        );

        sendButton = new Button("SEND");

        sendButton.setMinWidth(85);

        sendButton.setStyle(
                "-fx-background-color: " + GOLD + ";" +
                "-fx-text-fill: #080B10;" +
                "-fx-font-weight: bold;" +
                "-fx-padding: 10px 18px;" +
                "-fx-cursor: hand;"
        );

        sendButton.setDisable(true);
        messageInput.setEditable(false);

        sendButton.setOnAction(
                event -> handleKeyboardMessage()
        );

        messageInput.setOnAction(
                event -> handleKeyboardMessage()
        );

        HBox inputBox = new HBox(
                10,
                messageInput,
                sendButton
        );

        inputBox.setAlignment(Pos.CENTER);

        Label footer = new Label(
                "MAX AI / DESKTOP EDITION"
        );

        footer.setStyle(
                "-fx-text-fill: #777777;" +
                "-fx-font-size: 9px;"
        );

        VBox bottomPanel = new VBox(
                7,
                conversationTitle,
                conversationArea,
                inputBox,
                footer
        );

        bottomPanel.setPadding(
                new Insets(8, 20, 12, 20)
        );

        return bottomPanel;
    }

    // ==========================================
    // SEND REAL KEYBOARD MESSAGE
    // ==========================================

    private void handleKeyboardMessage() {

        if (shuttingDown
                || controller == null
                || !controller.isRunning()) {

            return;
        }

        String message =
                messageInput.getText().trim();

        if (message.isBlank()) {
            return;
        }

        boolean accepted =
                controller.submitKeyboardMessage(
                        message
                );

        if (accepted) {

            messageInput.clear();

            sendButton.setDisable(true);
            messageInput.setEditable(false);

            messageInput.setPromptText(
                    "Message submitted..."
            );

        } else {

            appendConversation(
                    "SYSTEM: Message not accepted. "
                    + "Wait for keyboard mode "
                    + "or try again when Max is ready."
            );
        }
    }

    // ==========================================
    // REAL CONVERSATION LOG
    // ==========================================

    private void appendConversation(String message) {

        if (conversationArea == null
                || message == null
                || message.isBlank()) {

            return;
        }

        final int MAX_LOG_CHARACTERS = 50000;

        conversationArea.appendText(
                "\n" + message + "\n"
        );

        int excessCharacters =
                conversationArea.getLength()
                - MAX_LOG_CHARACTERS;

        if (excessCharacters > 0) {

            String logText = conversationArea.getText();

            int trimPosition = logText.indexOf(
                    '\n',
                    excessCharacters
            );

            conversationArea.deleteText(
                    0,
                    trimPosition >= 0
                            ? trimPosition + 1
                            : excessCharacters
            );
        }

        conversationArea.positionCaret(
                conversationArea.getLength()
        );

        conversationArea.setScrollTop(Double.MAX_VALUE);
    }

    // ==========================================
    // REAL ASSISTANT STATES
    // ==========================================

    private void updateState(State state) {

        currentState = state;

        statusLabel.setText(state.name());

        boolean keyboardMode =
                state == State.KEYBOARD;

        sendButton.setDisable(!keyboardMode);
        messageInput.setEditable(keyboardMode);

        onlineLabel.setText(
                "\u25CF ENGINE ONLINE"
        );

        onlineLabel.setStyle(
                "-fx-text-fill: #65D99A;" +
                "-fx-font-size: 10px;"
        );

        switch (state) {

            case SLEEPING:

                outerRotation.setRate(0.45);
                innerRotation.setRate(0.45);

                pulseAnimation.setRate(0.5);

                core.setRadius(20);

                instructionLabel.setText(
                        "Waiting for wake word: MAX"
                );

                messageInput.setPromptText(
                        "Say Max to wake the assistant..."
                );

                break;

            case LISTENING:

                outerRotation.setRate(1.0);
                innerRotation.setRate(1.0);

                pulseAnimation.setRate(1.0);

                core.setRadius(23);

                instructionLabel.setText(
                        "Preparing or listening for voice input..."
                );

                messageInput.setPromptText(
                        "Say Keyboard mode to type..."
                );

                break;

            case THINKING:

                outerRotation.setRate(1.8);
                innerRotation.setRate(1.8);

                pulseAnimation.setRate(1.4);

                core.setRadius(25);

                instructionLabel.setText(
                        "Processing your request..."
                );

                messageInput.setPromptText(
                        "Max is thinking..."
                );

                break;

            case SPEAKING:

                outerRotation.setRate(1.2);
                innerRotation.setRate(1.2);

                pulseAnimation.setRate(1.8);

                core.setRadius(27);

                instructionLabel.setText(
                        "Max is preparing or speaking a response..."
                );

                messageInput.setPromptText(
                        "Please wait for Max to finish..."
                );

                break;

            case KEYBOARD:

                outerRotation.setRate(0.65);
                innerRotation.setRate(0.65);

                pulseAnimation.setRate(0.7);

                core.setRadius(22);

                instructionLabel.setText(
                        "Keyboard mode | Type your message"
                );

                messageInput.setPromptText(
                        "Type your message here..."
                );

                messageInput.requestFocus();

                break;

            case ERROR:

                outerRotation.setRate(0.25);
                innerRotation.setRate(0.25);

                pulseAnimation.setRate(0.3);

                core.setRadius(17);

                onlineLabel.setText(
                        "\u25CF ENGINE ERROR"
                );

                onlineLabel.setStyle(
                        "-fx-text-fill: #FF7777;" +
                        "-fx-font-size: 10px;"
                );

                instructionLabel.setText(
                        "Check the conversation log for details."
                );

                messageInput.setPromptText(
                        "Backend temporarily unavailable..."
                );

                break;

            case STOPPED:

                outerRotation.setRate(0.15);
                innerRotation.setRate(0.15);

                pulseAnimation.setRate(0.2);

                core.setRadius(15);

                onlineLabel.setText(
                        "\u25CF ENGINE OFFLINE"
                );

                onlineLabel.setStyle(
                        "-fx-text-fill: #888888;" +
                        "-fx-font-size: 10px;"
                );

                instructionLabel.setText(
                        "Max AI engine is not running."
                );

                messageInput.setPromptText(
                        "Assistant offline..."
                );

                break;
        }
    }

    // ==========================================
    // ANIMATION LIFECYCLE
    // ==========================================

    private void pauseAnimations() {

        for (Animation animation : animations) {

            animation.pause();
        }
    }

    private void resumeAnimations() {

        for (Animation animation : animations) {

            animation.play();
        }
    }

    private void stopAnimations() {

        for (Animation animation : animations) {

            animation.stop();
        }
    }

    // ==========================================
    // SYSTEM TRAY INITIALIZATION
    // STEP 305: STARTUP AND SHUTDOWN PROTECTION
    // ==========================================

    private void installSystemTray() {

        if (shuttingDown || trayIcon != null) {
            return;
        }

        if (!SystemTray.isSupported()) {

            appendConversation(
                    "SYSTEM: System tray is unavailable."
            );

            showMaxWindow();

            return;
        }

        EventQueue.invokeLater(() -> {

            if (shuttingDown || trayIcon != null) {
                return;
            }

            try {

                BufferedImage image = new BufferedImage(
                        32,
                        32,
                        BufferedImage.TYPE_INT_ARGB
                );

                Graphics2D graphics = image.createGraphics();

                try {

                    graphics.setRenderingHint(
                            RenderingHints.KEY_ANTIALIASING,
                            RenderingHints.VALUE_ANTIALIAS_ON
                    );

                    graphics.setColor(
                            new java.awt.Color(8, 11, 16)
                    );

                    graphics.fillOval(0, 0, 32, 32);

                    graphics.setColor(
                            new java.awt.Color(255, 213, 74)
                    );

                    graphics.setStroke(
                            new java.awt.BasicStroke(2)
                    );

                    graphics.drawOval(3, 3, 26, 26);
                    graphics.drawOval(8, 8, 16, 16);

                    graphics.fillOval(12, 12, 8, 8);

                } finally {

                    graphics.dispose();
                }

                PopupMenu menu = new PopupMenu();

                MenuItem openItem =
                        new MenuItem("Open Max");

                MenuItem quitItem =
                        new MenuItem("Quit Max");

                openItem.addActionListener(event ->
                        Platform.runLater(this::showMaxWindow)
                );

                quitItem.addActionListener(event ->
                        Platform.runLater(this::requestShutdown)
                );

                menu.add(openItem);
                menu.addSeparator();
                menu.add(quitItem);

                TrayIcon icon = new TrayIcon(
                        image,
                        "Max AI Assistant",
                        menu
                );

                icon.setImageAutoSize(true);

                icon.addActionListener(event ->
                        Platform.runLater(this::showMaxWindow)
                );

                // Prevent installation if shutdown
                // has already been requested.

                if (shuttingDown) {
                    return;
                }

                SystemTray.getSystemTray().add(icon);

                trayIcon = icon;

                // Shutdown may have started while
                // the system tray icon was being added.

                if (shuttingDown) {

                    SystemTray.getSystemTray().remove(icon);

                    trayIcon = null;

                    return;
                }

                System.out.println(
                        "MAX: System tray initialized."
                );

                // If Max entered sleep before the tray
                // became ready, hide the window now.

                Platform.runLater(() -> {

                    if (!shuttingDown
                            && trayIcon == icon
                            && currentState == State.SLEEPING) {

                        hideMaxWindow();
                    }
                });

            } catch (Exception e) {

                System.err.println(
                        "MAX: System tray error: "
                        + e.getMessage()
                );

                Platform.runLater(() -> {

                    if (shuttingDown) {
                        return;
                    }

                    appendConversation(
                            "SYSTEM: Unable to initialize system tray."
                    );

                    showMaxWindow();
                });
            }
        });
    }

    // ==========================================
    // SHOW MAX WINDOW
    // ==========================================

    private void showMaxWindow() {

        if (primaryStage == null) {
            return;
        }

        if (!primaryStage.isShowing()) {

            primaryStage.show();
        }

        primaryStage.setIconified(false);

        if (firstWindowDisplay) {

            primaryStage.centerOnScreen();

            firstWindowDisplay = false;
        }

        primaryStage.toFront();

        primaryStage.requestFocus();

        updateAnimationVisibility();
    }

    // ==========================================
    // HIDE MAX WINDOW
    // ==========================================

    private void hideMaxWindow() {

        if (primaryStage == null) {
            return;
        }

        if (shuttingDown) {

            if (!shutdownWaitInProgress) {

                requestShutdown();
            }

            return;
        }

        if (trayIcon == null) {

            requestShutdown();

        } else {

            primaryStage.hide();

            pauseAnimations();
        }
    }

    // ==========================================
    // ANIMATION VISIBILITY
    // ==========================================

    private void updateAnimationVisibility() {

        if (primaryStage != null
                && primaryStage.isShowing()
                && !primaryStage.isIconified()
                && !shuttingDown) {

            resumeAnimations();

        } else {

            pauseAnimations();
        }
    }

    // ==========================================
    // REMOVE SYSTEM TRAY ICON
    // ==========================================

    private void removeSystemTray() {

        EventQueue.invokeLater(() -> {

            TrayIcon icon = trayIcon;

            if (icon != null) {

                SystemTray.getSystemTray().remove(icon);

                trayIcon = null;
            }
        });
    }

    // ==========================================
    // PERMANENT APPLICATION SHUTDOWN
    // ==========================================

    private void finishShutdown() {

        EventQueue.invokeLater(() -> {

            try {

                TrayIcon icon = trayIcon;

                if (icon != null) {

                    SystemTray.getSystemTray().remove(icon);

                    trayIcon = null;
                }

                System.out.println(
                        "MAX: System tray cleanup completed."
                );

                Platform.runLater(Platform::exit);

            } catch (Exception e) {

                System.err.println(
                        "MAX: Tray cleanup failed: "
                        + e.getMessage()
                );

                Platform.runLater(() -> {

                    shutdownWaitInProgress = false;

                    statusLabel.setText("SHUTDOWN PENDING");

                    instructionLabel.setText(
                            "Tray cleanup failed. Retry Quit Max."
                    );

                    appendConversation(
                            "SYSTEM: Tray cleanup failed."
                    );
                });
            }
        });
    }

    private void requestShutdown() {

        if (shutdownWaitInProgress) {
            return;
        }

        shuttingDown = true;

        shutdownWaitInProgress = true;

        sendButton.setDisable(true);

        messageInput.setEditable(false);

        statusLabel.setText("SHUTTING DOWN");

        instructionLabel.setText(
                "Releasing Max AI resources..."
        );

        showMaxWindow();

        stopAnimations();

        if (controller == null) {

            finishShutdown();

            return;
        }

        controller.stopBackend();

        Thread shutdownWaiter = new Thread(() -> {

            boolean terminated = false;

            try {

                terminated =
                        controller.awaitBackendTermination(
                                30000
                        );

            } catch (InterruptedException e) {

                Thread.currentThread().interrupt();
            }

            final boolean completed = terminated;

            Platform.runLater(() -> {

                if (completed) {

                    System.out.println(
                            "MAX: Backend terminated successfully."
                    );

                    finishShutdown();

                } else {

                    shutdownWaitInProgress = false;

                    statusLabel.setText("SHUTDOWN PENDING");

                    instructionLabel.setText(
                            "Cleanup is still pending. "
                            + "Select Quit Max again to recheck."
                    );

                    appendConversation(
                            "SYSTEM: Shutdown timeout. "
                            + "Backend termination is not confirmed."
                    );
                }
            });

        }, "Max-Desktop-Shutdown-Waiter");

        shutdownWaiter.setDaemon(false);

        shutdownWaiter.start();
    }

    // ==========================================
    // APPLICATION LIFECYCLE CLEANUP
    // ==========================================

    @Override
    public void stop() {

        shuttingDown = true;

        stopAnimations();

        if (controller != null) {

            controller.stopBackend();
        }

        removeSystemTray();
    }

    // ==========================================
    // APPLICATION ENTRY POINT
    // ==========================================

    public static void main(String[] args) {

        launch(args);
    }
}