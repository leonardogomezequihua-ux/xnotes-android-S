# Reglas del proyecto xnotes-android

Estas reglas son obligatorias para cualquier sesión de trabajo en este repositorio. Léelas antes de hacer cambios.

## 1. No tocar código nativo C++ / CMake
- **NO modifiques** ningún archivo C++ (`.cpp`, `.cc`, `.c`, `.h`, `.hpp`) ni `CMakeLists.txt` a menos que sea absolutamente indispensable.
- Si consideras que es indispensable, **consúltalo primero con el usuario** antes de editar.
- Las librerías nativas viven en `app/src/main/cpp/`:
  - `pdf_jni.cpp` → JNI sobre PDFium (`libxnotespdf`).
  - `ts_jni.c` + grammars de tree-sitter → JNI de code highlighting (`libxnotests`).
  - `CMakeLists.txt` → build de ambas librerías compartidas.

## 2. Nueva funcionalidad solo en Kotlin + Jetpack Compose
- Toda nueva funcionalidad debe implementarse en **Kotlin** y **Jetpack Compose**.
- Código fuente principal: `app/src/main/java/com/xnotes/`.
- No uses C++ ni JNI para nuevas features.

## 3. Verificación de compilación tras cambios significativos
- Después de realizar cambios significativos en el código, ejecuta siempre:
  ```
  ./gradlew assembleDebug
  ```
- Verifica que el proyecto siga compilando sin errores antes de considerar el trabajo terminado.

---

## Resumen de arquitectura (para contexto)

### Almacenamiento local
- No usa SQLite/Room SQL. Persistencia basada en archivos JSON + ZIP.
- Formato de nota: `.xnote` (ZIP con `manifest.json` deflateado + assets STORED: imágenes, audio, PDF embebido, templates).
- `DocumentCodec.kt` lee/escribe bundles `.xnote`.
- `JsonStore.kt` para ajustes y metadatos bajo `filesDir/config/` (`settings.json`, `view_states.json`, `created_times.json`, `doc_meta.json`, `audio_positions.json`).
- Carpeta de trabajo vía Storage Access Framework (SAF `OpenDocumentTree`); fallback `useInternalStorage()`.
- `AppStorageDocumentsProvider` es un `DocumentsProvider` propio.
- Modelo: `Document` → lista de `Page` → `CanvasItem` (Stroke, ImageItem, AudioItem, TextItem, ShapeItem, ConnectorItem, TapeItem).
- `DocumentKind.kt` distingue NOTE (`.xnote`), PDF, CANVAS (`.xcanvas`).

### Interfaz (Jetpack Compose)
- Actividad única: `EditorActivity` (`singleTask`). `MainActivity` es alias a `EditorActivity`.
- `BackstageView` enum: `HOME`, `PREFERENCES`, `ABOUT`, `TRASH`.
- Capa base: `Backstage` (explorador de archivos, sidebar/rail/drawer, búsqueda, create, share, export).
- Capa superior: `EditorScreen` con `SplitHost` (split view, landscape lado a lado, portrait apilado) y `EditorPane` (toolbar + canvas).
- Notas paginadas: `Toolbar` + `ReadingIslands` (AndroidView OpenGL).
- Canvas infinito: `InfiniteToolbar` + `CanvasView` (AndroidView).
- Ajustes en `settings/` (`Settings.kt`, `Preferences.kt`, `SettingsRepository.kt`).
- Estado global: `Editor` (`ui/Editor.kt`).

### Código nativo C++ / JNI (solo lectura, no modificar)
- `libxnotests`: Tree-sitter + 20 grammars, JNI en `ts_jni.c` (`nativeHighlight`, `nativeCaptureNames`). Binding Kotlin: `platform/TreeSitter.kt`.
- `libxnotespdf`: PDFium, JNI en `pdf_jni.cpp`. PDFium no es thread-safe (usa `PdfiumThread`). Binding Kotlin: `platform/PdfiumNative.kt`, `PdfiumDocument.kt`, `PdfiumThread.kt`.
- El lienzo de dibujo (ink, shapes, canvas infinito, render OpenGL ES) está **todo en Kotlin** (`canvas/`, `gl/`, `core/infinite/`, `core/stroke/`). No hay C++ del lienzo.