"""Browser integration test. Run after packaging the server."""
import os
import unittest
from playwright.sync_api import expect, sync_playwright
import test_steam


class Dashboard(unittest.TestCase):
    def test_library_workflow(self):
        server = test_steam.Features()
        self.addCleanup(server.doCleanups)
        server.setUp()
        with sync_playwright() as playwright:
            browser = getattr(playwright, os.getenv("TEST_BROWSER", "chromium")).launch()
            page = browser.new_page(viewport={"width": 1280, "height": 800})
            errors = []
            page.on("pageerror", lambda error: errors.append(str(error)))
            page.route("https://**/*", lambda route: route.abort())
            page.on("dialog", lambda dialog: dialog.accept())
            url = f"http://127.0.0.1:{server.port}/"
            page.goto(url)
            click = lambda name: page.get_by_role("button", name=name, exact=True).click()
            expect(page.get_by_text("Your library is empty")).to_be_visible()
            click("Add manual game")
            page.get_by_label("Game title").fill("Local quest")
            click("Add game")
            page.locator(".card").filter(has_text="Local quest").click()
            click("Add achievement")
            page.get_by_label("Achievement name").fill("First win")
            click("Save achievement")
            page.get_by_role("checkbox", name="First win").click()
            expect(page.get_by_text("Completion · 100.00%")).to_be_visible()
            page.get_by_role("link", name="← Game library").click()
            page.get_by_label("Steam game name").fill("Example")
            click("Search Steam")
            expect(page.get_by_role("button", name="Same title")).to_have_count(2)
            page.get_by_role("button", name="Same title").first.click()
            expect(page.get_by_text("dlc · Parent game · Studio")).to_be_visible()
            click("Add to library")
            click("Link Steam account")
            page.get_by_label("Steam profile URL, vanity name, or SteamID64").fill("demo-player")
            click("Link account")
            page.get_by_label("Sort").select_option("highest")
            expect(page.locator(".card").first).to_contain_text("Local quest")
            page.get_by_label("Sort").select_option("lowest")
            expect(page.locator(".card").first).to_contain_text("Same title")
            page.locator(".card").first.click()
            expect(page.get_by_text("Unlocked", exact=True)).to_be_visible()
            expect(page.get_by_text("Locked", exact=True)).to_be_visible()
            expect(page.get_by_text("12.5% of Steam players")).to_be_visible()
            click("Sync with Steam")
            expect(page.get_by_text("1 of 1 games synced.")).to_be_visible()
            server.steam.mode = "limited"
            click("Sync with Steam")
            expect(page.locator("#notice")).to_contain_text("rate limiting")
            expect(page.get_by_text("Completion · 50.00%")).to_be_visible()
            server.stop()
            server.start()
            page.reload()
            expect(page.get_by_text("Completion · 50.00%")).to_be_visible()
            expect(page.locator("#account")).to_have_text("Steam account")
            page.set_viewport_size({"width": 375, "height": 760})
            self.assertTrue(page.evaluate("document.documentElement.scrollWidth <= innerWidth"))
            page.get_by_role("link", name="← Game library").click()
            expect(page.locator(".card")).to_have_count(2)
            self.assertTrue(page.evaluate("document.documentElement.scrollWidth <= innerWidth"))
            click("Steam account")
            click("Unlink account")
            expect(page.locator("#account")).to_have_text("Link Steam account")
            page.locator(".card").filter(has_text="Local quest").click()
            expect(page.get_by_role("checkbox", name="First win")).to_be_checked()
            click("Remove game")
            expect(page.locator(".card")).to_have_count(1)
            self.assertEqual(errors, [])
            browser.close()


if __name__ == "__main__":
    unittest.main()
