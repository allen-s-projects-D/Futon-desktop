use adw::prelude::*;
use gtk4::prelude::*;
use gtk4::{Align, Box as GtkBox, Button, Label, Orientation, Stack};
use gtk4 as gtk;

fn main() {
    let application = adw::Application::builder()
        .application_id("io.github.landwarderer.kon")
        .build();
    application.connect_activate(build_window);
    application.run();
}

fn build_window(application: &adw::Application) {
    let root = GtkBox::new(Orientation::Vertical, 0);
    let header = adw::HeaderBar::new();
    header.set_title_widget(Some(&Label::new(Some("Kon"))));
    root.append(&header);

    let body = GtkBox::new(Orientation::Horizontal, 0);
    let sidebar = GtkBox::new(Orientation::Vertical, 6);
    sidebar.set_margin_top(16);
    sidebar.set_margin_bottom(16);
    sidebar.set_margin_start(12);
    sidebar.set_margin_end(12);
    sidebar.set_width_request(180);

    let stack = Stack::new();
    stack.set_hexpand(true);
    stack.set_vexpand(true);
    stack.set_transition_type(gtk::StackTransitionType::Crossfade);

    let sections = [
        ("library", "Library"),
        ("discover", "Discover"),
        ("history", "History"),
        ("downloads", "Downloads"),
        ("sources", "Sources"),
        ("sync", "Phone Sync"),
        ("settings", "Settings"),
    ];

    for (page_id, title) in sections {
        let page = GtkBox::new(Orientation::Vertical, 12);
        page.set_margin_top(32);
        page.set_margin_start(32);
        page.set_margin_end(32);
        page.set_halign(Align::Start);

        let heading = Label::new(Some(title));
        heading.add_css_class("title-1");
        heading.set_halign(Align::Start);
        page.append(&heading);

        let description = Label::new(Some(
            "This Rust-native workspace is being built alongside the existing Kon release.",
        ));
        description.set_wrap(true);
        description.set_halign(Align::Start);
        page.append(&description);
        stack.add_titled(&page, Some(page_id), title);

        let button = Button::with_label(title);
        let stack_for_button = stack.clone();
        let page_id = page_id.to_owned();
        button.connect_clicked(move |_| stack_for_button.set_visible_child_name(&page_id));
        sidebar.append(&button);
    }

    body.append(&sidebar);
    body.append(&stack);
    root.append(&body);

    let window = adw::ApplicationWindow::new(application);
    window.set_title(Some("Kon"));
    window.set_default_size(1180, 820);
    window.set_content(Some(&root));
    window.present();
}
