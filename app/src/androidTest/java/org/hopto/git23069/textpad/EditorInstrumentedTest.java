package org.hopto.git23069.textpad;

import android.content.Intent;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.view.View;
import android.view.ViewGroup;
import android.view.inspector.WindowInspector;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Before;
import org.junit.Test;
import org.hopto.git23069.textpad.core.TextCodec;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.Assert.*;

public class EditorInstrumentedTest {
    private TextpadApplication app;
    @Before public void reset() {
        app = (TextpadApplication) InstrumentationRegistry.getInstrumentation().getTargetContext().getApplicationContext();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            app.tabs.clear(); app.selectedTab = -1; app.events.clear(); app.exiting = false; app.readOnlyMode = false; app.settings.prefs.edit().clear().commit();
            app.getSharedPreferences("files", 0).edit().remove("recent").commit();
        });
    }
    private Uri seed(String name, byte[] contents) throws Exception {
        Uri uri = DocumentsContract.buildDocumentUri("org.hopto.git23069.textpad.test.documents", name);
        try (OutputStream out = app.getContentResolver().openOutputStream(uri, "wt")) { out.write(contents); }
        return uri;
    }
    private ActivityScenario<MainActivity> launch(Uri uri) {
        Intent intent = new Intent(app, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        if (uri != null) intent.setAction(Intent.ACTION_VIEW).setDataAndType(uri, "text/plain")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        return ActivityScenario.launch(intent);
    }
    private void waitFor(java.util.function.BooleanSupplier ready) throws Exception {
        long deadline = System.currentTimeMillis() + 30000;
        while (System.currentTimeMillis() < deadline) {
            AtomicReference<Boolean> result = new AtomicReference<>(false);
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> result.set(ready.getAsBoolean()));
            if (result.get()) return;
            Thread.sleep(50);
        }
        fail("Timed out waiting for editor operation");
    }
    private byte[] read(Uri uri) throws Exception { try (InputStream in = app.getContentResolver().openInputStream(uri)) { return DocumentStore.readLimited(in); } }
    private View button(View view, String description) {
        if (view.getContentDescription() != null && description.contentEquals(view.getContentDescription())) return view;
        if (view instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) {
            View found = button(group.getChildAt(i), description); if (found != null) return found;
        }
        return null;
    }
    private View findViewWithHint(View view, String hint) {
        if (view instanceof android.widget.TextView tv && tv.getHint() != null && hint.contentEquals(tv.getHint())) return tv;
        if (view instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) {
            View found = findViewWithHint(group.getChildAt(i), hint); if (found != null) return found;
        }
        return null;
    }

    private void answerLineDeletion(int buttonId) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            var windows = WindowInspector.getGlobalWindowViews();
            View dialog = windows.get(windows.size() - 1);
            assertEquals("Delete the entire current line? You can undo this after leaving read-only mode.",
                    ((android.widget.TextView) dialog.findViewById(android.R.id.message)).getText().toString());
            dialog.findViewById(buttonId).performClick();
        });
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
    }

    @Test public void entryScreenShowsAnEmptyRecentListAndCanCreateADocument() throws Exception {
        try (var scenario = launch(null)) {
            scenario.onActivity(activity -> {
                View home = activity.findViewById(R.id.recent_files);
                assertEquals(View.VISIBLE, home.getVisibility());
                assertEquals("No recent files yet.", ((android.widget.TextView) activity.findViewById(R.id.recent_files_empty)).getText().toString());
                assertTrue(button(home, "Open file").isEnabled());
                button(home, "New document").performClick();
                assertNotNull(app.current());
                assertEquals(View.GONE, home.getVisibility());
                app.close(app.currentTab().id);
                assertEquals(View.VISIBLE, home.getVisibility());
                assertNotNull(activity.findViewById(R.id.recent_files_empty));
            });
        }
    }

    @Test public void entryScreenOpensRecentFilesAndRemembersTheirOrderAcrossRecreation() throws Exception {
        Uri notes = seed("Notes.txt", "A recent note".getBytes(StandardCharsets.UTF_8));
        Uri shopping = seed("Shopping.txt", "[ ] Milk".getBytes(StandardCharsets.UTF_8));
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            app.store.remember(notes, "Notes.txt");
            app.store.remember(shopping, "Shopping.txt");
        });
        try (var scenario = launch(null)) {
            scenario.onActivity(activity -> {
                ViewGroup list = activity.findViewById(R.id.recent_file_list);
                assertEquals(2, list.getChildCount());
                assertEquals("Open recent file: Shopping.txt", list.getChildAt(0).getContentDescription());
                button(list, "Open recent file: Notes.txt").performClick();
            });
            waitFor(() -> app.current() != null && DocumentStore.same(notes, app.current().uri));
            scenario.onActivity(activity -> {
                assertEquals("A recent note", ((CodeEditor) activity.findViewById(R.id.editor)).getText().toString());
                app.close(app.currentTab().id);
                ViewGroup list = activity.findViewById(R.id.recent_file_list);
                assertEquals(2, list.getChildCount());
                assertEquals("Open recent file: Notes.txt", list.getChildAt(0).getContentDescription());
            });
            scenario.recreate();
            scenario.onActivity(activity -> {
                ViewGroup list = activity.findViewById(R.id.recent_file_list);
                assertEquals(2, list.getChildCount());
                assertEquals("Open recent file: Notes.txt", list.getChildAt(0).getContentDescription());
                button(list, "Open recent file: Shopping.txt").performClick();
            });
            waitFor(() -> app.current() != null && DocumentStore.same(shopping, app.current().uri));
            scenario.onActivity(activity -> {
                assertEquals("[ ] Milk", ((CodeEditor) activity.findViewById(R.id.editor)).getText().toString());
                app.close(app.currentTab().id);
                assertEquals(2, ((ViewGroup) activity.findViewById(R.id.recent_file_list)).getChildCount());
            });
        }
    }

    @Test public void nativeEditorSavesUnicodeAndMixedTerminatorsThroughSaf() throws Exception {
        Uri uri = seed("unicode.txt", "\ufeffone\r\n😀 café\nالعربية\r".getBytes(StandardCharsets.UTF_8));
        try (var scenario = launch(uri)) {
            waitFor(() -> app.current() != null);
            scenario.onActivity(activity -> {
                CodeEditor editor = activity.findViewById(R.id.editor);
                View saveBtn = button(activity.getWindow().getDecorView(), "Save file");
                assertEquals("one\n😀 café\nالعربية\n", editor.getText().toString());
                assertFalse(saveBtn.isEnabled());
                editor.getText().insert(0, "x");
                assertTrue(saveBtn.isEnabled());
                editor.getText().delete(0, 1);
                assertFalse(saveBtn.isEnabled());
                editor.getText().insert(0, "prefix ");
                assertTrue(saveBtn.isEnabled());
                app.save(app.current(), null);
            });
            waitFor(() -> !app.current().saving && !app.current().buffer.dirty());
            scenario.onActivity(activity -> {
                assertFalse(button(activity.getWindow().getDecorView(), "Save file").isEnabled());
            });
            assertArrayEquals("\ufeffprefix one\r\n😀 café\nالعربية\r".getBytes(StandardCharsets.UTF_8),read(uri));
            int backupsAfterFirstSave = app.store.backups().size();
            assertTrue(backupsAfterFirstSave > 0);
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> app.save(app.current(), null));
            assertEquals(backupsAfterFirstSave, app.store.backups().size());
        }
    }

    @Test public void duplicateTabsShareTextAndKeepSeparateSelectionsAcrossRecreation() throws Exception {
        Uri uri = seed("tabs.txt", "first\nsecond\nthird\n".getBytes(StandardCharsets.UTF_8));
        try (var scenario = launch(uri)) {
            waitFor(() -> app.current() != null);
            scenario.onActivity(activity -> {
                CodeEditor editor = activity.findViewById(R.id.editor); editor.setSelection(3);
                app.duplicate(); assertSame(app.tabs.get(0).document,app.tabs.get(1).document);
                editor.setSelection(editor.length()); editor.getText().append("😀");
                app.selectedTab = app.tabs.get(0).id; app.refresh();
                assertEquals(3,editor.getSelectionStart()); assertTrue(editor.getText().toString().endsWith("😀"));
                button(activity.getWindow().getDecorView(),"Toggle read-only mode").performClick();
                assertNull(editor.getKeyListener());
            });
            scenario.recreate();
            scenario.onActivity(activity -> {
                CodeEditor editor = activity.findViewById(R.id.editor);
                assertEquals(2,app.tabs.size()); assertEquals(3,editor.getSelectionStart());
                assertTrue(editor.getText().toString().endsWith("😀")); assertTrue(app.current().buffer.dirty());
                assertTrue(app.readOnlyMode);
                assertNull(editor.getKeyListener());
                assertTrue(button(activity.getWindow().getDecorView(),"Toggle todo").isEnabled());
            });
        }
    }

    @Test public void toolbarUndoRedoAndIndentUseTheSharedHistory() throws Exception {
        try (var scenario = launch(null)) {
            scenario.onActivity(activity -> {
                View saveBtn = button(activity.getWindow().getDecorView(), "Save file");
                assertFalse(saveBtn.isEnabled());
                app.newDocument(); CodeEditor editor = activity.findViewById(R.id.editor);
                assertFalse(saveBtn.isEnabled());
                editor.getText().append("hello\nworld"); editor.setSelection(0,editor.length());
                assertTrue(saveBtn.isEnabled());
                button(activity.getWindow().getDecorView(),"Increase indentation").performClick();
                assertEquals("    hello\n    world",editor.getText().toString());
                button(activity.getWindow().getDecorView(),"Undo").performClick(); assertEquals("hello\nworld",editor.getText().toString());
                button(activity.getWindow().getDecorView(),"Redo").performClick(); assertEquals("    hello\n    world",editor.getText().toString());
                editor.setSelection(0); assertEquals(0,editor.getSelectionStart());
                button(activity.getWindow().getDecorView(),"Go to bottom of file").performClick();
                assertEquals(editor.length(),editor.getSelectionStart()); assertEquals(editor.length(),editor.getSelectionEnd());
                button(activity.getWindow().getDecorView(),"Toggle read-only mode").performClick();
                assertNull(editor.getKeyListener());
                assertFalse(button(activity.getWindow().getDecorView(),"Undo").isEnabled());
                assertTrue(button(activity.getWindow().getDecorView(),"Toggle todo").isEnabled());
                button(activity.getWindow().getDecorView(),"Toggle read-only mode").performClick();
                assertNotNull(editor.getKeyListener());
                assertTrue(button(activity.getWindow().getDecorView(),"Undo").isEnabled());
                assertTrue(button(activity.getWindow().getDecorView(),"Toggle todo").isEnabled());
                app.settings.prefs.edit().putInt("dividerDashes", 12).commit();
                editor.getText().append("\n");
                button(activity.getWindow().getDecorView(),"Insert date").performClick();
                assertTrue(editor.getText().toString().endsWith(java.time.LocalDate.now().toString()));
                editor.getText().append("\n");
                button(activity.getWindow().getDecorView(),"Insert time").performClick();
                assertTrue(editor.getText().toString().matches("(?s).*\\n([1-9]|1[0-2]):[0-5][0-9] (AM|PM)$"));
                editor.getText().append("\n");
                button(activity.getWindow().getDecorView(),"Insert dividing line").performClick();
                assertTrue(editor.getText().toString().endsWith("\n------------"));
                editor.getText().append("\ntask item");
                editor.setSelection(editor.length());
                button(activity.getWindow().getDecorView(),"Toggle todo").performClick();
                assertTrue(editor.getText().toString().endsWith("\n[ ] task item"));
                button(activity.getWindow().getDecorView(),"Toggle todo").performClick();
                assertTrue(editor.getText().toString().endsWith("\n[X] task item"));
                button(activity.getWindow().getDecorView(),"Toggle todo").performClick();
                assertTrue(editor.getText().toString().endsWith("\n[C] task item"));
                button(activity.getWindow().getDecorView(),"Undo").performClick();
                assertTrue(editor.getText().toString().endsWith("\n[X] task item"));
                button(activity.getWindow().getDecorView(),"Redo").performClick();
                assertTrue(editor.getText().toString().endsWith("\n[C] task item"));
                button(activity.getWindow().getDecorView(),"Toggle todo").performClick();
                assertTrue(editor.getText().toString().endsWith("\n[ ] task item"));
                editor.getText().replace(0, editor.length(), "    indented\n  [ ] open\n\t[X] done");
                editor.setSelection(4); // cursor on indented line
                button(activity.getWindow().getDecorView(),"Toggle todo").performClick();
                assertEquals("    [ ] indented\n  [ ] open\n\t[X] done", editor.getText().toString());
                button(activity.getWindow().getDecorView(),"Undo").performClick();
                assertEquals("    indented\n  [ ] open\n\t[X] done", editor.getText().toString());
                editor.setSelection(0, editor.length()); // select all 3 mixed lines
                button(activity.getWindow().getDecorView(),"Toggle todo").performClick();
                assertEquals("    [ ] indented\n  [ ] open\n\t[X] done", editor.getText().toString());
                button(activity.getWindow().getDecorView(),"Toggle todo").performClick();
                assertEquals("    [X] indented\n  [X] open\n\t[X] done", editor.getText().toString());
                button(activity.getWindow().getDecorView(),"Toggle todo").performClick();
                assertEquals("    [C] indented\n  [C] open\n\t[C] done", editor.getText().toString());
                button(activity.getWindow().getDecorView(),"Toggle todo").performClick();
                assertEquals("    [ ] indented\n  [ ] open\n\t[ ] done", editor.getText().toString());
                editor.getText().replace(0, editor.length(), "  - plain\n\n\t* [x] done\n+ [c] cancelled\n[ ]open");
                editor.setSelection(0, editor.length());
                button(activity.getWindow().getDecorView(),"Toggle todo").performClick();
                assertEquals("  - [ ] plain\n\n\t* [x] done\n+ [c] cancelled\n[ ]open", editor.getText().toString());
                button(activity.getWindow().getDecorView(),"Toggle todo").performClick();
                assertEquals("  - [X] plain\n\n\t* [x] done\n+ [c] cancelled\n[X]open", editor.getText().toString());
                button(activity.getWindow().getDecorView(),"Toggle todo").performClick();
                assertEquals("  - [C] plain\n\n\t* [C] done\n+ [c] cancelled\n[C]open", editor.getText().toString());
                button(activity.getWindow().getDecorView(),"Toggle todo").performClick();
                assertEquals("  - [ ] plain\n\n\t* [ ] done\n+ [ ] cancelled\n[ ]open", editor.getText().toString());
                editor.getText().replace(0, editor.length(), "line1\nline2\nline3");
                editor.setSelection(6); // cursor on line2
                button(activity.getWindow().getDecorView(),"Move line up").performClick();
                assertEquals("line2\nline1\nline3", editor.getText().toString());
                button(activity.getWindow().getDecorView(),"Move line down").performClick();
                assertEquals("line1\nline2\nline3", editor.getText().toString());
                editor.setSelection(0, 8); // select line1 and line2
                button(activity.getWindow().getDecorView(),"Move line down").performClick();
                assertEquals("line3\nline1\nline2", editor.getText().toString());
                button(activity.getWindow().getDecorView(),"Move line up").performClick();
                assertEquals("line1\nline2\nline3", editor.getText().toString());
                editor.getText().append("\ntask item");
                // Find in open files cycles through matches in current file and switches tabs when reaching the end.
                app.newDocument();
                editor.getText().append("alpha task\nbeta task");
                long secondTab = app.selectedTab;
                long firstTab = app.tabs.get(0).id;
                app.selectedTab = firstTab; app.refresh();
                editor.setSelection(0);
                button(activity.getWindow().getDecorView(),"Find in open files").performClick();
                android.widget.EditText findInput = (android.widget.EditText) findViewWithHint(activity.getWindow().getDecorView(),"Find text");
                findInput.setText("task");
                assertNotNull(editor.getSearchPattern());
                button(activity.getWindow().getDecorView(),"Next match").performClick();
                assertEquals(firstTab,app.selectedTab);
                assertFalse(editor.isFocused());
                button(activity.getWindow().getDecorView(),"Next match").performClick();
                assertEquals(secondTab,app.selectedTab);
                assertEquals(6,editor.getSelectionStart()); assertEquals(10,editor.getSelectionEnd());
                button(activity.getWindow().getDecorView(),"Next match").performClick();
                assertEquals(secondTab,app.selectedTab);
                assertEquals(16,editor.getSelectionStart()); assertEquals(20,editor.getSelectionEnd());
                button(activity.getWindow().getDecorView(),"Next match").performClick();
                assertEquals(firstTab,app.selectedTab);
                button(activity.getWindow().getDecorView(),"Close find").performClick();
                assertNull(editor.getSearchPattern());
            });
        }
    }

    @Test public void externallyChangedFileIsNotOverwrittenWithoutConfirmation() throws Exception {
        Uri uri = seed("external.txt", "original".getBytes(StandardCharsets.UTF_8));
        try (var scenario = launch(uri)) {
            waitFor(() -> app.current() != null);
            AtomicReference<TextpadApplication.Event> event = new AtomicReference<>();
            scenario.onActivity(activity -> {
                ((CodeEditor) activity.findViewById(R.id.editor)).getText().append(" edited");
                app.detach(activity); app.attach(new TextpadApplication.Listener() {
                    public void refresh() {} public void event(TextpadApplication.Event e) { event.set(e); }
                });
            });
            seed("external.txt","changed elsewhere".getBytes(StandardCharsets.UTF_8));
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> app.save(app.current(),null));
            waitFor(() -> event.get() != null);
            assertNotNull(event.get().conflict()); assertArrayEquals("changed elsewhere".getBytes(StandardCharsets.UTF_8),read(uri));
            assertTrue(app.current().buffer.dirty());
            scenario.onActivity(activity -> app.detach(app.listener));
        }
    }

    @Test public void readOnlyProviderIsSelectableAndNotEditable() throws Exception {
        Uri uri = seed("readonly.txt", "read only".getBytes(StandardCharsets.UTF_8));
        try (var scenario = launch(uri)) {
            waitFor(() -> app.current() != null);
            scenario.onActivity(activity -> {
                assertFalse(app.current().writable); CodeEditor editor = activity.findViewById(R.id.editor);
                assertNull(editor.getKeyListener()); editor.setSelection(0,4); assertEquals(4,editor.getSelectionEnd());
                button(activity.getWindow().getDecorView(), "Toggle read-only mode").performClick();
                assertFalse(activity.findViewById(R.id.line_input).isEnabled());
                assertFalse(button(activity.getWindow().getDecorView(), "Add line below cursor").isEnabled());
                for (String action : new String[]{"Insert date", "Insert time", "Insert dividing line", "Toggle todo"})
                    assertFalse(button(activity.getWindow().getDecorView(), action).isEnabled());
            });
        }
    }

    @Test public void readOnlyComposerReceivesDateTimeAndDividerWithoutEditingTheDocument() throws Exception {
        String original = "[ ] first\n  note";
        Uri uri = seed("line-tools.txt", original.getBytes(StandardCharsets.UTF_8));
        try (var scenario = launch(uri)) {
            waitFor(() -> app.current() != null);
            scenario.onActivity(activity -> {
                app.settings.prefs.edit().putInt("dividerDashes", 12).commit();
                View decor = activity.getWindow().getDecorView();
                CodeEditor editor = activity.findViewById(R.id.editor);
                editor.setSelection(0, editor.length());
                long documentState = app.current().buffer.state();
                button(decor, "Toggle read-only mode").performClick();
                android.widget.EditText input = activity.findViewById(R.id.line_input);
                for (String action : new String[]{"Insert date", "Insert time", "Insert dividing line", "Toggle todo"})
                    assertTrue(button(decor, action).isEnabled());
                button(decor, "Insert dividing line").performClick();
                assertEquals("------------", input.getText().toString());
                assertTrue(button(decor, "Add line below cursor").isEnabled());
                input.setText("before after"); input.setSelection(7, 12);
                String date = java.time.LocalDate.now().toString();
                button(decor, "Insert date").performClick();
                assertEquals("before " + date, input.getText().toString());
                assertEquals(input.length(), input.getSelectionEnd()); assertTrue(input.hasFocus());
                input.setSelection(0, 6);
                button(decor, "Insert time").performClick();
                assertTrue(input.getText().toString().matches("([1-9]|1[0-2]):[0-5][0-9] (AM|PM) " + date));
                input.setSelection(0, input.length());
                button(decor, "Insert dividing line").performClick();
                assertEquals("------------", input.getText().toString());
                assertEquals(input.length(), input.getSelectionEnd()); assertTrue(input.hasFocus());
                assertEquals(original, editor.getText().toString());
                assertEquals(original, app.current().buffer.text());
                assertEquals(documentState, app.current().buffer.state()); assertFalse(app.current().buffer.dirty());
                assertFalse(button(decor, "Undo").isEnabled()); assertTrue(button(decor, "Toggle todo").isEnabled());
                activity.findViewById(R.id.line_composer_toggle).performClick();
                for (String action : new String[]{"Insert date", "Insert time", "Insert dividing line", "Toggle todo"})
                    assertFalse(button(decor, action).isEnabled());
                activity.findViewById(R.id.line_composer_toggle).performClick();
                for (String action : new String[]{"Insert date", "Insert time", "Insert dividing line", "Toggle todo"})
                    assertTrue(button(decor, action).isEnabled());
                button(decor, "Filter uncompleted tasks").performClick();
                for (String action : new String[]{"Insert date", "Insert time", "Insert dividing line", "Toggle todo"})
                    assertFalse(button(decor, action).isEnabled());
                button(decor, "Filter uncompleted tasks").performClick();
                assertEquals("------------", input.getText().toString());
                assertFalse(app.current().buffer.dirty());
                editor.setSelection(editor.length());
                button(decor, "Add line below cursor").performClick();
                assertEquals(original + "\n  ------------", app.current().buffer.text());
                assertTrue(app.current().buffer.dirty());
            });
        }
    }

    @Test public void readOnlyComposerCyclesTaskMarkersWithoutEditingExistingLines() throws Exception {
        String original = "[ ] first\n  note";
        Uri uri = seed("line-task-markers.txt", original.getBytes(StandardCharsets.UTF_8));
        try (var scenario = launch(uri)) {
            waitFor(() -> app.current() != null);
            scenario.onActivity(activity -> {
                View decor = activity.getWindow().getDecorView();
                CodeEditor editor = activity.findViewById(R.id.editor);
                editor.setSelection(0, editor.length());
                long documentState = app.current().buffer.state();
                button(decor, "Toggle read-only mode").performClick();
                View task = button(decor, "Toggle todo"); assertTrue(task.isEnabled());
                android.widget.EditText input = activity.findViewById(R.id.line_input);
                task.performClick(); assertEquals("[ ] ", input.getText().toString());
                assertEquals(4, input.getSelectionEnd()); assertTrue(input.hasFocus());
                input.setText("buy milk"); input.setSelection(4, 8);
                for (String marker : new String[]{"[ ]", "[X]", "[C]", "[ ]"}) {
                    task.performClick(); assertEquals(marker + " buy milk", input.getText().toString());
                    assertEquals("milk", input.getText().subSequence(input.getSelectionStart(), input.getSelectionEnd()).toString());
                    assertTrue(input.hasFocus());
                }
                input.setText("  - buy milk"); input.setSelection(input.length());
                for (String marker : new String[]{"[ ]", "[X]", "[C]", "[ ]"}) {
                    task.performClick(); assertEquals("  - " + marker + " buy milk", input.getText().toString());
                }
                input.setText("\t* [x] done"); task.performClick();
                assertEquals("\t* [C] done", input.getText().toString());
                input.setText("+ [c] cancelled"); task.performClick();
                assertEquals("+ [ ] cancelled", input.getText().toString());
                assertEquals(original, editor.getText().toString());
                assertEquals(documentState, app.current().buffer.state()); assertFalse(app.current().buffer.dirty());
                input.setText("buy milk"); task.performClick();
                activity.findViewById(R.id.line_composer_toggle).performClick(); assertFalse(task.isEnabled());
                activity.findViewById(R.id.line_composer_toggle).performClick(); assertTrue(task.isEnabled());
                assertEquals("[ ] buy milk", input.getText().toString());
                button(decor, "Filter uncompleted tasks").performClick(); assertFalse(task.isEnabled());
                button(decor, "Filter uncompleted tasks").performClick(); assertTrue(task.isEnabled());
                assertFalse(app.current().buffer.dirty());
                editor.setSelection(editor.length());
                button(decor, "Add line below cursor").performClick();
                assertEquals(original + "\n  [ ] buy milk", app.current().buffer.text());
                assertTrue(app.current().buffer.dirty());
            });
        }
    }

    @Test public void readOnlyComposerConfirmsLineDeletionAndKeepsTheDraftOpen() throws Exception {
        String original = "Before\r\n  remove 😀\n  After\r\n";
        Uri uri = seed("delete-line-composer.txt", original.getBytes(StandardCharsets.UTF_8));
        try (var scenario = launch(uri)) {
            waitFor(() -> app.current() != null);
            scenario.onActivity(activity -> {
                View decor = activity.getWindow().getDecorView();
                CodeEditor editor = activity.findViewById(R.id.editor);
                editor.setSelection(editor.getText().toString().indexOf("remove"));
                button(decor, "Toggle read-only mode").performClick();
                android.widget.EditText input = activity.findViewById(R.id.line_input);
                input.setText("draft 😀"); input.requestFocus();
                View delete = button(decor, "Delete current line");
                View less = button(decor, "Decrease new line indentation");
                assertTrue(((ViewGroup) delete.getParent()).indexOfChild(delete)
                        < ((ViewGroup) less.getParent()).indexOfChild(less));
                delete.performClick();
                assertEquals(original.replace("\r\n", "\n"), editor.getText().toString());
            });
            answerLineDeletion(android.R.id.button2);
            scenario.onActivity(activity -> {
                assertEquals(original.replace("\r\n", "\n"), app.current().buffer.text());
                assertFalse(app.current().buffer.dirty());
                button(activity.getWindow().getDecorView(), "Delete current line").performClick();
                // Reloading a buffer can reset its history state to zero. Even
                // identical text must invalidate the earlier confirmation.
                app.current().buffer = new org.hopto.git23069.textpad.core.DocumentBuffer(
                        TextCodec.split(original, TextCodec.Encoding.UTF8, false));
                activity.refresh();
            });
            answerLineDeletion(android.R.id.button1);
            scenario.onActivity(activity -> {
                assertEquals(original.replace("\r\n", "\n"), app.current().buffer.text());
                assertFalse(app.current().buffer.dirty());
                button(activity.getWindow().getDecorView(), "Delete current line").performClick();
            });
            answerLineDeletion(android.R.id.button1);
            scenario.onActivity(activity -> {
                View decor = activity.getWindow().getDecorView();
                CodeEditor editor = activity.findViewById(R.id.editor);
                android.widget.EditText input = activity.findViewById(R.id.line_input);
                assertEquals("Before\n  After\n", editor.getText().toString());
                assertEquals(7, editor.getSelectionEnd());
                assertNull(editor.getKeyListener());
                assertEquals(View.VISIBLE, activity.findViewById(R.id.line_composer_body).getVisibility());
                assertEquals("draft 😀", input.getText().toString()); assertTrue(input.hasFocus());
                try { assertArrayEquals("Before\r\n  After\r\n".getBytes(StandardCharsets.UTF_8), app.current().buffer.snapshot().bytes()); }
                catch (Exception e) { throw new AssertionError(e); }
                button(decor, "Add line below cursor").performClick();
                assertEquals("Before\n  After\n  draft 😀\n", editor.getText().toString());
                button(decor, "Toggle read-only mode").performClick();
                button(decor, "Undo").performClick(); assertEquals("Before\n  After\n", editor.getText().toString());
                button(decor, "Undo").performClick();
                try { assertArrayEquals(original.getBytes(StandardCharsets.UTF_8), app.current().buffer.snapshot().bytes()); }
                catch (Exception e) { throw new AssertionError(e); }
                assertFalse(app.current().buffer.dirty());
                button(decor, "Redo").performClick();
                editor.setSelection(editor.length());
                button(decor, "Toggle read-only mode").performClick();
            });
            for (String expected : new String[]{"Before\n  After", "Before", ""}) {
                scenario.onActivity(activity -> button(activity.getWindow().getDecorView(), "Delete current line").performClick());
                answerLineDeletion(android.R.id.button1);
                scenario.onActivity(activity -> {
                    assertEquals(expected, app.current().buffer.text());
                    assertEquals(View.VISIBLE, activity.findViewById(R.id.line_composer_body).getVisibility());
                });
            }
            scenario.onActivity(activity -> {
                View decor = activity.getWindow().getDecorView();
                assertFalse(button(decor, "Delete current line").isEnabled());
                ((android.widget.EditText) activity.findViewById(R.id.line_input)).setText("new");
                button(decor, "Fill blank line").performClick();
                assertEquals("new", app.current().buffer.text());
            });
        }
    }

    @Test public void readOnlyComposerFillsBlankLinesAndPreservesTerminatorsAndUndo() throws Exception {
        String original = "Before\r\n  \r\nAfter\r\n";
        Uri uri = seed("blank-line-composer.txt", original.getBytes(StandardCharsets.UTF_8));
        try (var scenario = launch(uri)) {
            waitFor(() -> app.current() != null);
            scenario.onActivity(activity -> {
                View decor = activity.getWindow().getDecorView();
                CodeEditor editor = activity.findViewById(R.id.editor);
                editor.setSelection(editor.getText().toString().indexOf("  ") + 1);
                button(decor, "Toggle read-only mode").performClick();
                android.widget.EditText input = activity.findViewById(R.id.line_input);
                android.widget.TextView hint = activity.findViewById(R.id.line_input_status);
                assertEquals("Fill line 2 · Indent: 2 spaces", hint.getText().toString());
                View add = button(decor, "Fill blank line"); assertNotNull(add);
                input.setText("filled"); add.performClick();
                String filled = "Before\n  filled\nAfter\n";
                assertEquals(filled, editor.getText().toString());
                assertEquals(4, app.current().buffer.lineCount());
                assertEquals(filled.indexOf("filled") + 6, editor.getSelectionEnd());
                assertEquals("Add below line 2 · Indent: 2 spaces", hint.getText().toString());
                input.setText("following"); add.performClick();
                assertEquals("Before\n  filled\n  following\nAfter\n", editor.getText().toString());
                button(decor, "Toggle read-only mode").performClick();
                button(decor, "Undo").performClick(); assertEquals(filled, editor.getText().toString());
                button(decor, "Undo").performClick();
                assertEquals(original.replace("\r\n", "\n"), editor.getText().toString());
                assertFalse(app.current().buffer.dirty());
                button(decor, "Redo").performClick();
                editor.setSelection(editor.length());
                button(decor, "Toggle read-only mode").performClick();
                assertEquals("Fill line 4 · Indent: 0 spaces", hint.getText().toString());
                input.setText("last"); button(decor, "Fill blank line").performClick();
                assertEquals("Before\n  filled\nAfter\nlast", editor.getText().toString());
                assertEquals(4, app.current().buffer.lineCount());
                try {
                    assertArrayEquals("Before\r\n  filled\r\nAfter\r\nlast".getBytes(StandardCharsets.UTF_8), app.current().buffer.snapshot().bytes());
                } catch (Exception e) { throw new AssertionError(e); }
                button(decor, "Toggle read-only mode").performClick();
                button(decor, "Undo").performClick(); assertEquals(filled, editor.getText().toString());
                button(decor, "Undo").performClick();
                assertFalse(app.current().buffer.dirty());
                try { assertArrayEquals(original.getBytes(StandardCharsets.UTF_8), app.current().buffer.snapshot().bytes()); }
                catch (Exception e) { throw new AssertionError(e); }
            });
        }
    }

    @Test public void readOnlyComposerAddsBelowTheCursorWithInferredIndentAndSharedUndo() throws Exception {
        String original = "Heading\r\n  first\r\n    nested\n  second";
        Uri uri = seed("line-composer.txt", original.getBytes(StandardCharsets.UTF_8));
        try (var scenario = launch(uri)) {
            waitFor(() -> app.current() != null);
            scenario.onActivity(activity -> {
                CodeEditor editor = activity.findViewById(R.id.editor);
                editor.setSelection(editor.getText().toString().indexOf("first") + 2);
                button(activity.getWindow().getDecorView(), "Toggle read-only mode").performClick();
                assertTrue(editor.isCursorVisible()); assertNull(editor.getKeyListener());
                android.widget.EditText input = activity.findViewById(R.id.line_input);
                input.setText("new 😀");
                button(activity.getWindow().getDecorView(), "Increase new line indentation").performClick();
                assertEquals("    ", app.currentTab().lineIndent);
                button(activity.getWindow().getDecorView(), "Add line below cursor").performClick();
                String expected = "Heading\n  first\n    new 😀\n    nested\n  second";
                assertEquals(expected, editor.getText().toString());
                assertEquals(expected, app.current().buffer.text());
                assertEquals(expected.indexOf("new 😀") + "new 😀".length(), editor.getSelectionEnd());
                assertEquals("", input.getText().toString());
                editor.getText().replace(0, editor.length(), "blocked");
                assertEquals(expected, editor.getText().toString());
                input.setText("next");
                input.getText().replace(0, input.length(), "bad\npaste");
                assertEquals("next", input.getText().toString());
                button(activity.getWindow().getDecorView(), "Decrease new line indentation").performClick();
                assertEquals("  ", app.currentTab().lineIndent);
                button(activity.getWindow().getDecorView(), "Add line below cursor").performClick();
                assertEquals(expected.replace("    new 😀\n", "    new 😀\n  next\n"), editor.getText().toString());
                button(activity.getWindow().getDecorView(), "Toggle read-only mode").performClick();
                button(activity.getWindow().getDecorView(), "Undo").performClick();
                assertEquals(expected, editor.getText().toString());
                button(activity.getWindow().getDecorView(), "Undo").performClick();
                assertEquals(original.replace("\r\n", "\n"), editor.getText().toString());
                assertFalse(app.current().buffer.dirty());
                button(activity.getWindow().getDecorView(), "Redo").performClick();
                try {
                    assertEquals(original.replace("  first\r\n", "  first\r\n    new 😀\r\n"),
                            new String(app.current().buffer.snapshot().bytes(), StandardCharsets.UTF_8));
                } catch (Exception e) { throw new AssertionError(e); }
            });
        }
    }

    @Test public void readOnlyComposerContinuesTasksOnExpansionNavigationAndRepeatedAdds() throws Exception {
        String original = "Heading\r\n  - [x] done\r\n\t* [c] stopped\r\n    [ ] open\r\nplain\r\n";
        Uri uri = seed("task-continuation.txt", original.getBytes(StandardCharsets.UTF_8));
        try (var scenario = launch(uri)) {
            waitFor(() -> app.current() != null);
            scenario.onActivity(activity -> {
                View decor = activity.getWindow().getDecorView();
                CodeEditor editor = activity.findViewById(R.id.editor);
                editor.setSelection(editor.getText().toString().indexOf("done"));
                button(decor, "Toggle read-only mode").performClick();
                android.widget.EditText input = activity.findViewById(R.id.line_input);
                View handle = activity.findViewById(R.id.line_composer_toggle);
                assertEquals("- [ ] ", input.getText().toString());
                assertEquals(input.length(), input.getSelectionEnd());
                assertEquals("  ", app.currentTab().lineIndent);
                assertFalse(app.current().buffer.dirty());

                // Clearing the suggestion sticks while editing; expansion prepares it again.
                input.setText(""); assertEquals("", input.getText().toString());
                button(decor, "Increase new line indentation").performClick();
                String adjustedIndent = app.currentTab().lineIndent;
                handle.performClick(); handle.performClick();
                assertEquals("- [ ] ", input.getText().toString());
                assertEquals(adjustedIndent, app.currentTab().lineIndent);
                editor.setSelection(editor.getText().toString().indexOf("stopped"));
                assertEquals("* [ ] ", input.getText().toString());
                assertEquals("\t", app.currentTab().lineIndent);
                editor.setSelection(editor.getText().toString().indexOf("plain"));
                assertEquals("", input.getText().toString());
                editor.setSelection(editor.getText().toString().indexOf("open"));
                assertEquals("[ ] ", input.getText().toString());
                assertEquals("    ", app.currentTab().lineIndent);

                input.append("keep this draft");
                handle.performClick();
                editor.setSelection(editor.getText().toString().indexOf("done"));
                handle.performClick();
                assertEquals("[ ] keep this draft", input.getText().toString());
                assertEquals("  ", app.currentTab().lineIndent);
                input.setText("");
                editor.setSelection(editor.getText().toString().indexOf("stopped"));
                assertEquals("* [ ] ", input.getText().toString());
                input.append("new 😀");
                button(decor, "Add line below cursor").performClick();
                String expected = original.replace("\t* [c] stopped\r\n", "\t* [c] stopped\r\n\t* [ ] new 😀\r\n");
                assertEquals(expected.replace("\r\n", "\n"), editor.getText().toString());
                assertEquals("* [ ] ", input.getText().toString());
                assertEquals(input.length(), input.getSelectionEnd()); assertTrue(input.hasFocus());
                assertEquals("\t", app.currentTab().lineIndent);
                input.append("again"); button(decor, "Add line below cursor").performClick();
                assertEquals(expected.replace("\t* [ ] new 😀\r\n", "\t* [ ] new 😀\r\n\t* [ ] again\r\n").replace("\r\n", "\n"),
                        editor.getText().toString());
                assertEquals("* [ ] ", input.getText().toString());
                button(decor, "Toggle read-only mode").performClick();
                button(decor, "Undo").performClick();
                assertEquals(expected.replace("\r\n", "\n"), editor.getText().toString());
                button(decor, "Undo").performClick();
                assertFalse(app.current().buffer.dirty());
                try { assertArrayEquals(original.getBytes(StandardCharsets.UTF_8), app.current().buffer.snapshot().bytes()); }
                catch (Exception e) { throw new AssertionError(e); }
            });
        }
    }

    @Test public void readOnlyComposerKeepsDraftsAcrossTabsAndRecreationAndProtectsTaskViews() throws Exception {
        try (var scenario = launch(null)) {
            scenario.onActivity(activity -> {
                app.newDocument();
                CodeEditor editor = activity.findViewById(R.id.editor);
                editor.getText().append("[ ] first\n  [ ] nested"); editor.setSelection(0);
                button(activity.getWindow().getDecorView(), "Toggle read-only mode").performClick();
                android.widget.EditText input = activity.findViewById(R.id.line_input);
                input.setText("draft");
                button(activity.getWindow().getDecorView(), "Increase new line indentation").performClick();
                input.requestFocus();
                activity.findViewById(R.id.line_composer_toggle).performClick();
                assertEquals(View.GONE, activity.findViewById(R.id.line_composer_body).getVisibility());
                assertFalse(input.hasFocus());
                assertEquals("draft", app.currentTab().lineDraft);
                assertEquals("  ", app.currentTab().lineIndent);
                app.duplicate(); assertEquals("[ ] ", input.getText().toString());
                assertEquals(View.GONE, activity.findViewById(R.id.line_composer_body).getVisibility());
                app.selectedTab = app.tabs.get(0).id; app.refresh();
                assertEquals("draft", input.getText().toString());
                assertEquals("  ", app.currentTab().lineIndent);
            });
            scenario.recreate();
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            scenario.onActivity(activity -> {
                android.widget.EditText input = activity.findViewById(R.id.line_input);
                assertEquals("draft", input.getText().toString());
                assertEquals("  ", app.currentTab().lineIndent);
                assertEquals(View.GONE, activity.findViewById(R.id.line_composer_body).getVisibility());
                View handle = activity.findViewById(R.id.line_composer_toggle);
                int stripHeight = Math.round(13 * activity.getResources().getDisplayMetrics().density);
                assertEquals(stripHeight, handle.getHeight());
                assertEquals(stripHeight, ((View) handle.getParent()).getHeight());
                assertEquals("Expand Add one line", activity.findViewById(R.id.line_composer_toggle).getContentDescription());
                button(activity.getWindow().getDecorView(), "Toggle read-only mode").performClick();
                button(activity.getWindow().getDecorView(), "Toggle read-only mode").performClick();
                assertEquals(View.GONE, activity.findViewById(R.id.line_composer_body).getVisibility());
                activity.findViewById(R.id.line_composer_toggle).performClick();
                assertEquals(View.VISIBLE, activity.findViewById(R.id.line_composer_body).getVisibility());
                assertEquals("Collapse Add one line", activity.findViewById(R.id.line_composer_toggle).getContentDescription());
                assertEquals("draft", input.getText().toString());
                assertEquals("  ", app.currentTab().lineIndent);
                button(activity.getWindow().getDecorView(), "Filter uncompleted tasks").performClick();
                assertFalse(input.isEnabled());
                assertFalse(button(activity.getWindow().getDecorView(), "Add line below cursor").isEnabled());
                button(activity.getWindow().getDecorView(), "Filter uncompleted tasks").performClick();
                CodeEditor editor = activity.findViewById(R.id.editor);
                editor.setSelection(editor.length());
                assertEquals("  ", app.currentTab().lineIndent);
                button(activity.getWindow().getDecorView(), "Add line below cursor").performClick();
                assertEquals("[ ] first\n  [ ] nested\n  draft", app.current().buffer.text());
            });
        }
    }

    private boolean cursorHasRowMargin(CodeEditor editor) {
        android.text.Layout layout = editor.getLayout();
        if (layout == null || editor.isLayoutRequested()) return false;
        int line = layout.getLineForOffset(editor.getSelectionEnd());
        int top = layout.getLineTop(line) - editor.getScrollY();
        int bottom = layout.getLineBottom(line) - editor.getScrollY();
        int height = editor.getHeight() - editor.getTotalPaddingTop() - editor.getTotalPaddingBottom();
        int margin = layout.getLineBottom(line) - layout.getLineTop(line);
        return top >= margin && bottom <= height - margin;
    }

    @Test public void composerResizingRevealsTheCursorWithMinimalScrollingAndRowMargin() throws Exception {
        String original = ("A wrapped line " + "with more text ".repeat(40) + "\n").repeat(100);
        Uri uri = seed("composer-scroll.txt", original.getBytes(StandardCharsets.UTF_8));
        AtomicReference<CodeEditor> shownEditor = new AtomicReference<>();
        int[] before = new int[3];
        int cursor = original.length() / 2 + 200;
        try (var scenario = launch(uri)) {
            waitFor(() -> app.current() != null);
            scenario.onActivity(activity -> {
                CodeEditor editor = activity.findViewById(R.id.editor); shownEditor.set(editor);
                editor.setSelection(cursor);
                button(activity.getWindow().getDecorView(), "Toggle read-only mode").performClick();
                activity.findViewById(R.id.line_composer_toggle).performClick();
            });
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            scenario.onActivity(activity -> {
                CodeEditor editor = shownEditor.get();
                View handle = activity.findViewById(R.id.line_composer_toggle);
                handle.setFocusableInTouchMode(true); handle.requestFocus();
                android.text.Layout layout = editor.getLayout();
                int row = layout.getLineForOffset(cursor);
                int rowHeight = layout.getLineBottom(row) - layout.getLineTop(row);
                int height = editor.getHeight() - editor.getTotalPaddingTop() - editor.getTotalPaddingBottom();
                // The cursor starts just inside the collapsed viewport's lower margin.
                editor.scrollTo(0, layout.getLineBottom(row) + rowHeight - height);
                before[0] = editor.getScrollY(); before[1] = height;
                handle.performClick();
            });
            waitFor(() -> cursorHasRowMargin(shownEditor.get()));
            scenario.onActivity(activity -> {
                CodeEditor editor = shownEditor.get();
                int height = editor.getHeight() - editor.getTotalPaddingTop() - editor.getTotalPaddingBottom();
                assertEquals("Expansion scrolls by exactly the lost viewport height", before[0] + before[1] - height, editor.getScrollY());
                assertEquals(cursor, editor.getSelectionEnd());
                before[0] = editor.getScrollY();
                activity.findViewById(R.id.line_composer_toggle).performClick();
            });
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            scenario.onActivity(activity -> {
                CodeEditor editor = shownEditor.get();
                assertEquals("Collapse leaves an already visible row in place", before[0], editor.getScrollY());
                // Also check a row at the top edge, in the middle of a wrapped logical line.
                int row = editor.getLayout().getLineForOffset(cursor);
                editor.scrollTo(0, editor.getLayout().getLineTop(row));
                activity.findViewById(R.id.line_composer_toggle).performClick();
            });
            waitFor(() -> cursorHasRowMargin(shownEditor.get()));
            scenario.onActivity(activity -> {
                CodeEditor editor = shownEditor.get();
                int row = editor.getLayout().getLineForOffset(cursor);
                assertEquals(editor.getLayout().getLineTop(row) * 2 - editor.getLayout().getLineBottom(row), editor.getScrollY());
                before[0] = editor.getScrollY();
                // Simulate keyboard insets while the separate draft input owns focus.
                android.widget.EditText input = activity.findViewById(R.id.line_input);
                input.setText("keep this draft"); input.setSelection(4); input.requestFocus();
                View root = editor.getRootView().findViewById(android.R.id.content);
                View content = ((ViewGroup) root).getChildAt(0);
                before[2] = content.getPaddingBottom();
                content.setPadding(content.getPaddingLeft(), content.getPaddingTop(), content.getPaddingRight(), before[2] + 120);
            });
            waitFor(() -> cursorHasRowMargin(shownEditor.get()));
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            scenario.onActivity(activity -> {
                CodeEditor editor = shownEditor.get();
                android.widget.EditText input = activity.findViewById(R.id.line_input);
                assertEquals("A resize leaves a safely visible row in place", before[0], editor.getScrollY());
                assertEquals(cursor, editor.getSelectionEnd());
                assertTrue(input.hasFocus()); assertEquals(4, input.getSelectionEnd());
                assertEquals("keep this draft", input.getText().toString());
                assertFalse(app.current().buffer.dirty());
            });
        }
    }

    @Test public void readOnlyCursorCanBeRepositionedByTouch() throws Exception {
        Uri uri = seed("line-cursor.txt", "first\n  second\nthird".getBytes(StandardCharsets.UTF_8));
        try (var scenario = launch(uri)) {
            waitFor(() -> app.current() != null);
            scenario.onActivity(activity -> {
                CodeEditor editor = activity.findViewById(R.id.editor); editor.setSelection(0);
                button(activity.getWindow().getDecorView(), "Toggle read-only mode").performClick();
            });
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            scenario.onActivity(activity -> {
                CodeEditor editor = activity.findViewById(R.id.editor);
                android.text.Layout layout = editor.getLayout();
                float x = editor.getTotalPaddingLeft() + layout.getPrimaryHorizontal(10) - editor.getScrollX();
                int visualLine = layout.getLineForOffset(10);
                float y = editor.getTotalPaddingTop() + (layout.getLineTop(visualLine) + layout.getLineBottom(visualLine)) / 2f - editor.getScrollY();
                long now = android.os.SystemClock.uptimeMillis();
                android.view.MotionEvent down = android.view.MotionEvent.obtain(now, now, android.view.MotionEvent.ACTION_DOWN, x, y, 0);
                android.view.MotionEvent up = android.view.MotionEvent.obtain(now, now + 30, android.view.MotionEvent.ACTION_UP, x, y, 0);
                editor.dispatchTouchEvent(down); editor.dispatchTouchEvent(up); down.recycle(); up.recycle();
                assertEquals(1, app.current().buffer.lineAt(editor.getSelectionEnd()));
                assertEquals("  ", app.currentTab().lineIndent);
                assertFalse(editor.getShowSoftInputOnFocus());
                android.widget.EditText input = activity.findViewById(R.id.line_input); input.setText("added");
                button(activity.getWindow().getDecorView(), "Add line below cursor").performClick();
                assertEquals("first\n  second\n  added\nthird", app.current().buffer.text());
            });
        }
    }

    @Test public void tasksViewHidesLinesAndSavesEditsWithoutLosingHiddenText() throws Exception {
        String original = "Unrelated introduction\n# Shopping\n[X] Finished project\n    [X] Finished step\n"
                + "    [ ] Buy milk\n        Remember organic\n    [X] Finished sibling\n"
                + "[ ] Buy apples\n[X] Finished last task\n";
        String filtered = "# Shopping\n[X] Finished project\n    [ ] Buy milk\n"
                + "        Remember organic\n[ ] Buy apples";
        Uri uri = seed("task-filter.txt", original.replace("\n", "\r\n").getBytes(StandardCharsets.UTF_8));
        try (var scenario = launch(uri)) {
            waitFor(() -> app.current() != null);
            scenario.onActivity(activity -> {
                CodeEditor editor = activity.findViewById(R.id.editor);
                editor.setSelection(original.indexOf("apples"));
                button(activity.getWindow().getDecorView(), "Filter uncompleted tasks").performClick();
                assertTrue(app.currentTab().tasksOnly);
                assertEquals(filtered, editor.getText().toString());
                assertArrayEquals(new int[]{1, 2, 4, 5, 7}, editor.lineMap);
                assertEquals(filtered.indexOf("apples"), editor.getSelectionStart());
                assertEquals(original, app.current().buffer.text());
                assertFalse(app.current().buffer.dirty());
                editor.getText().insert(editor.length(), "\nblocked");
                assertEquals(filtered, editor.getText().toString());
                int hiddenGap = filtered.indexOf("\n[ ] Buy apples");
                editor.getText().delete(hiddenGap, hiddenGap + 1);
                assertEquals(filtered, editor.getText().toString());
                int apples = filtered.indexOf("apples");
                editor.getText().replace(apples, apples + "apples".length(), "pears");
                assertEquals(original.replace("apples", "pears"), app.current().buffer.text());
                app.save(app.current(), null);
            });
            waitFor(() -> !app.current().saving && !app.current().buffer.dirty());
            assertArrayEquals(original.replace("apples", "pears").replace("\n", "\r\n").getBytes(StandardCharsets.UTF_8), read(uri));
            scenario.recreate();
            scenario.onActivity(activity -> {
                CodeEditor editor = activity.findViewById(R.id.editor);
                assertEquals(filtered.replace("apples", "pears"), editor.getText().toString());
                editor.setSelection(editor.getText().toString().indexOf("pears"));
                button(activity.getWindow().getDecorView(), "Filter uncompleted tasks").performClick();
                assertEquals(original.replace("apples", "pears"), editor.getText().toString());
                assertEquals(original.indexOf("apples"), editor.getSelectionStart());
            });
        }
    }

    @Test public void tasksViewWithNoOpenTasksIsEmptyAndRestoresAllLines() throws Exception {
        String original = "Plain notes\n[X] Finished task\n";
        Uri uri = seed("no-open-tasks.txt", original.getBytes(StandardCharsets.UTF_8));
        try (var scenario = launch(uri)) {
            waitFor(() -> app.current() != null);
            scenario.onActivity(activity -> {
                CodeEditor editor = activity.findViewById(R.id.editor);
                button(activity.getWindow().getDecorView(), "Filter uncompleted tasks").performClick();
                assertEquals("", editor.getText().toString());
                assertEquals(original, app.current().buffer.text());
                button(activity.getWindow().getDecorView(), "Filter uncompleted tasks").performClick();
                assertEquals(original, editor.getText().toString());
                assertFalse(app.current().buffer.dirty());
            });
        }
    }

    @Test public void tasksViewKeepsDividerHeadingsAndMapsHeadingEditsToTheFullText() throws Exception {
        String original = "Unrelated notes\n\nShopping\n-----\n[ ] Milk\n[X] Bread\n"
                + "\nFinished section\n---\n[X] Done\n";
        String filtered = "\nShopping\n-----\n[ ] Milk";
        Uri uri = seed("divider-headings.txt", original.replace("\n", "\r\n").getBytes(StandardCharsets.UTF_8));
        try (var scenario = launch(uri)) {
            waitFor(() -> app.current() != null);
            scenario.onActivity(activity -> {
                CodeEditor editor = activity.findViewById(R.id.editor);
                View toggle = button(activity.getWindow().getDecorView(), "Filter uncompleted tasks");
                toggle.performClick();
                assertEquals(filtered, editor.getText().toString());
                assertArrayEquals(new int[]{1, 2, 3, 4}, editor.lineMap);
                assertFalse(app.current().buffer.dirty());
                editor.getText().replace(1, 1 + "Shopping".length(), "Groceries");
                assertEquals(original.replace("Shopping", "Groceries"), app.current().buffer.text());
                toggle.performClick();
                assertEquals(original.replace("Shopping", "Groceries"), editor.getText().toString());
            });
            assertArrayEquals(original.replace("\n", "\r\n").getBytes(StandardCharsets.UTF_8), read(uri));
        }
    }

    @Test public void tasksViewKeepsDividerHeadingsAtFileStartWithoutAddingABlankLine() throws Exception {
        String original = "Shopping\n---\n[ ] Milk\n[X] Bread\n\nFinished section\n---\n[X] Done\n";
        Uri uri = seed("top-heading.txt", original.getBytes(StandardCharsets.UTF_8));
        try (var scenario = launch(uri)) {
            waitFor(() -> app.current() != null);
            scenario.onActivity(activity -> {
                CodeEditor editor = activity.findViewById(R.id.editor);
                View toggle = button(activity.getWindow().getDecorView(), "Filter uncompleted tasks");
                toggle.performClick();
                assertEquals("Shopping\n---\n[ ] Milk", editor.getText().toString());
                assertArrayEquals(new int[]{0, 1, 2}, editor.lineMap);
                assertFalse(app.current().buffer.dirty());
                editor.getText().replace(0, "Shopping".length(), "Groceries");
                assertEquals(original.replace("Shopping", "Groceries"), app.current().buffer.text());
                toggle.performClick();
                assertEquals(original.replace("Shopping", "Groceries"), editor.getText().toString());
            });
        }
    }

    @Test public void leavingTasksViewScrollsToTheCursorInTheFullDocument() throws Exception {
        String original = "[ ] First task\n" + "[X] Completed before target\n".repeat(250)
                + "[ ] Task to keep visible\n" + "[X] Completed after target\n".repeat(250);
        int realCursor = original.indexOf("keep visible") + "keep visible".length();
        Uri uri = seed("task-cursor.txt", original.getBytes(StandardCharsets.UTF_8));
        AtomicReference<CodeEditor> shownEditor = new AtomicReference<>();
        try (var scenario = launch(uri)) {
            waitFor(() -> app.current() != null);
            scenario.onActivity(activity -> {
                CodeEditor editor = activity.findViewById(R.id.editor);
                shownEditor.set(editor);
                button(activity.getWindow().getDecorView(), "Filter uncompleted tasks").performClick();
            });
            waitFor(() -> shownEditor.get().getLayout() != null && !shownEditor.get().isLayoutRequested());
            scenario.onActivity(activity -> {
                CodeEditor editor = shownEditor.get();
                assertEquals("[ ] First task\n[ ] Task to keep visible", editor.getText().toString());
                editor.setSelection(editor.length());
                editor.scrollTo(0, 0);
                button(activity.getWindow().getDecorView(), "Filter uncompleted tasks").performClick();
                assertEquals(realCursor, editor.getSelectionStart());
                assertEquals(original, editor.getText().toString());
            });
            waitFor(() -> {
                CodeEditor editor = shownEditor.get();
                android.text.Layout layout = editor.getLayout();
                if (layout == null || editor.isLayoutRequested()) return false;
                int line = layout.getLineForOffset(editor.getSelectionStart());
                int top = layout.getLineTop(line) + editor.getTotalPaddingTop() - editor.getScrollY();
                int bottom = layout.getLineBottom(line) + editor.getTotalPaddingTop() - editor.getScrollY();
                return top >= editor.getTotalPaddingTop() && bottom <= editor.getHeight() - editor.getTotalPaddingBottom();
            });
            scenario.onActivity(activity -> {
                assertEquals(realCursor, shownEditor.get().getSelectionStart());
                assertFalse(app.current().buffer.dirty());
                assertTrue(shownEditor.get().getScrollY() > 0);
            });
        }
    }

    @Test public void tenMiBFileOpensEditsAndSavesOnDevice() throws Exception {
        byte[] bytes = new byte[TextCodec.MAX_BYTES]; java.util.Arrays.fill(bytes,(byte) 'a');
        // Keep paragraphs reasonably short; long-line behavior is exercised by the first paragraph.
        for (int i = 1023; i < bytes.length; i += 1024) bytes[i] = '\n';
        Uri uri = seed("large.txt",bytes);
        try (var scenario = launch(uri)) {
            waitFor(() -> app.current() != null);
            scenario.onActivity(activity -> {
                CodeEditor editor = activity.findViewById(R.id.editor); assertEquals(TextCodec.MAX_BYTES,editor.length());
                editor.getText().replace(0,1,"b"); app.save(app.current(),null);
            });
            waitFor(() -> !app.current().saving && !app.current().buffer.dirty());
            byte[] result = read(uri); assertEquals(bytes.length,result.length); assertEquals('b',result[0]);
        }
    }

    @Test public void exitPromptsEachUnsavedFileInSequence() throws Exception {
        Uri uri = seed("exit-save.txt", "before".getBytes(StandardCharsets.UTF_8));
        try (var scenario = launch(uri)) {
            waitFor(() -> app.current() != null);
            scenario.onActivity(activity -> {
                CodeEditor editor = activity.findViewById(R.id.editor);
                editor.getText().append(" after");
                app.newDocument();
                editor.getText().append("discard this");
                app.newDocument();
                editor.getText().append("cancel on this");
                assertEquals(3, app.tabs.size());
                activity.exitApp();
                assertTrue(app.exiting);
                assertEquals(app.tabs.get(0).id, app.selectedTab);
            });
        }
    }

    private android.widget.ListView findListView(View view) {
        if (view instanceof android.widget.ListView list) return list;
        if (view instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) {
            android.widget.ListView found = findListView(group.getChildAt(i)); if (found != null) return found;
        }
        return null;
    }

    @Test public void aboutMenuItemShowsInstalledVersion() throws Exception {
        var info = app.getPackageManager().getPackageInfo(app.getPackageName(), android.content.pm.PackageManager.PackageInfoFlags.of(0));
        String expected = "Version " + info.versionName + " (" + info.getLongVersionCode() + ")\n" + app.getPackageName();
        try (var scenario = launch(null)) {
            scenario.onActivity(activity -> button(activity.getWindow().getDecorView(), "More options").performClick());
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                var windows = WindowInspector.getGlobalWindowViews();
                android.widget.ListView list = findListView(windows.get(windows.size() - 1));
                assertNotNull(list);
                int index = -1;
                for (int i = 0; i < list.getAdapter().getCount(); i++) {
                    Object item = list.getAdapter().getItem(i);
                    if (item instanceof android.view.MenuItem menuItem && "About…".contentEquals(menuItem.getTitle())) {
                        index = i; break;
                    }
                }
                assertTrue("About menu item not found", index >= 0);
                list.performItemClick(null, index, list.getAdapter().getItemId(index));
            });
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                var windows = WindowInspector.getGlobalWindowViews();
                View dialog = windows.get(windows.size() - 1);
                assertEquals(expected, ((android.widget.TextView) dialog.findViewById(android.R.id.message)).getText().toString());
                dialog.findViewById(android.R.id.button1).performClick();
            });
        }
    }
}
