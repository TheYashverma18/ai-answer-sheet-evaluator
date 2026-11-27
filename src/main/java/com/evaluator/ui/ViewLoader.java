package com.evaluator.ui;

import com.evaluator.app.AppContext;
import javafx.fxml.FXMLLoader;
import javafx.scene.Parent;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.net.URL;

/**
 * Loads an FXML screen and creates its controller.
 *
 * <p>Controllers that need app services declare a constructor {@code (AppContext ctx)};
 * the controller factory below calls it. Controllers without one use their no-arg constructor.
 */
public final class ViewLoader {

    private ViewLoader() {
    }

    /** Loads the FXML and returns the root node. The controller is available via {@link #loadWithController}. */
    public static Parent load(String fxmlPath, AppContext ctx) {
        return loadWithController(fxmlPath, ctx).root();
    }

    public record Loaded<C>(Parent root, C controller) {
    }

    public static <C> Loaded<C> loadWithController(String fxmlPath, AppContext ctx) {
        URL url = ViewLoader.class.getResource(fxmlPath);
        if (url == null) {
            throw new IllegalArgumentException("Screen not found: " + fxmlPath);
        }
        FXMLLoader loader = new FXMLLoader(url);
        loader.setControllerFactory(type -> createController(type, ctx));
        try {
            Parent root = loader.load();
            Accessibility.linkLabels(root);   // screen readers: name every field after its label
            return new Loaded<>(root, loader.getController());
        } catch (IOException e) {
            throw new IllegalStateException("Could not open screen " + fxmlPath, e);
        }
    }

    private static Object createController(Class<?> type, AppContext ctx) {
        try {
            try {
                Constructor<?> withContext = type.getConstructor(AppContext.class);
                return withContext.newInstance(ctx);
            } catch (NoSuchMethodException e) {
                return type.getConstructor().newInstance();
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Could not create controller " + type.getName(), e);
        }
    }
}
