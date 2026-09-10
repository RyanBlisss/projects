import base64
import requests
from time import sleep

API_CREDENTIALS = (
    b"40559549ZinHpPOCoLdOWHQKWtsncdCboSmEm:pGh5hnhW2HyTrmrfX2UiyAZ6fh9AeTTNgs8bf763Pq4"
)

# ── ANSI colors ────────────────────────────────────────────────────────────────
RESET = "\033[0m"
BOLD = "\033[1m"
DIM = "\033[2m"
GREEN = "\033[32m"
RED = "\033[31m"
CYAN = "\033[36m"
WHITE = "\033[97m"
YELLOW = "\033[33m"


def colored(text, *codes):
    return "".join(codes) + str(text) + RESET


def profit_color(value):
    return GREEN if value >= 0 else RED


def fmt(value, currency="EUR"):
    sign = "+" if value > 0 else ""
    return f"{sign}{value:,.2f} {currency}"


# ── Fetch ──────────────────────────────────────────────────────────────────────
credentials = base64.b64encode(API_CREDENTIALS).decode("utf-8")
headers = {
    "Authorization": f"Basic {credentials}",
    "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36",
}
response = requests.get(
    "https://live.trading212.com/api/v0/equity/account/summary",
    headers=headers,
)
data = response.json()

total = data["totalValue"]
cash = data["cash"]["availableToTrade"]
reserved = data["cash"]["reservedForOrders"]
in_pies = data["cash"]["inPies"]
inv_value = data["investments"]["currentValue"]
inv_cost = data["investments"]["totalCost"]
realized = data["investments"]["realizedProfitLoss"]
unrealized = data["investments"]["unrealizedProfitLoss"]
currency = data["currency"]
total_return = ((total - inv_cost) / inv_cost * 100) if inv_cost else 0

# ── Render ─────────────────────────────────────────────────────────────────────
W = 48


def divider(char="─"):
    print(colored(char * W, DIM))


def row(label, value, value_color=WHITE):
    pad = W - len(label) - len(str(value)) - 2
    print(f"  {colored(label, DIM)}{'.' * pad}{colored(value, BOLD, value_color)}")


for i in range(100):
    print()
print(colored("╭" + "─" * (W - 2) + "╮", DIM))
print(
    colored("│", DIM)
    + colored(f"  TRADING 212  ·  Účet #{data['id']}".center(W - 2), BOLD, CYAN)
    + colored("│", DIM)
)
print(colored("╰" + "─" * (W - 2) + "╯", DIM))
print()

print(colored("  PORTFÓLIO", BOLD, WHITE))
divider()
row("Celková hodnota", f"{total:,.2f} {currency}")
row("Investovaná suma", f"{inv_cost:,.2f} {currency}")
row("Aktuálna hodnota", f"{inv_value:,.2f} {currency}")
row("Celkový výnos", f"{fmt(total_return, '%')}", profit_color(total_return))
print()
print(colored("  ZISK / STRATA", BOLD, WHITE))
divider()
row("Nerealizovaný zisk", fmt(unrealized, currency), profit_color(unrealized))
row("Realizovaný zisk", fmt(realized, currency), profit_color(realized))
print()
print(colored("  HOTOVOSŤ", BOLD, WHITE))
divider()
row("Dostupné na obchodovanie", f"{cash:,.2f} {currency}")
row("Rezervované", f"{reserved:,.2f} {currency}")
row("V Pies", f"{in_pies:,.2f} {currency}")
print()
divider()
print()


#
# sleep(6)
#
# credentials = base64.b64encode(API_CREDENTIALS).decode("utf-8")
# headers = {"Authorization": f"Basic {credentials}"}
# response = requests.get(
#     "https://live.trading212.com/api/v0/equity/portfolio",
#     headers=headers,
# )
# data = response.status_code
#
# print(data)
#

# response = requests.get(
#     "https://live.trading212.com/api/v0/equity/portfolio",
#     headers=headers,
# )


response = requests.get(
    "https://live.trading212.com/api/v0/equity/positions",
    headers=headers,
)
print(response.status_code, repr(response.text))
positions = response.json()

# response = requests.get(
#     "https://live.trading212.com/api/v0/equity/positions",
#     headers=headers,
# )
# positions = response.json()
#
# print(colored("  MOJE INVESTÍCIE", BOLD, WHITE))
# divider()
#
# total_value = 0
# for p in sorted(
#     positions, key=lambda p: p["walletImpact"]["currentValue"], reverse=True
# ):
#     name = p["instrument"]["name"]
#     ticker = p["instrument"]["ticker"]
#     native_ccy = p["instrument"]["currency"]
#     qty = p["quantity"]
#     avg = p["averagePricePaid"]
#     cur = p["currentPrice"]
#
#     wallet = p["walletImpact"]
#     pnl = wallet["unrealizedProfitLoss"]
#     cost = wallet["totalCost"]
#     value = wallet["currentValue"]
#     pct = (pnl / cost * 100) if cost else 0
#     total_value += value
#
#     print(f"  {colored(name, WHITE)} {colored(f'({ticker})', DIM)}")
#     print(
#         f"    {qty:g}x @ {avg:,.2f} → {cur:,.2f} {native_ccy}   "
#         + colored(fmt(pct, "%"), BOLD, profit_color(pct))
#         + colored(f"  ({fmt(pnl, wallet['currency'])})", profit_color(pnl))
#     )
#     print(colored(f"    hodnota: {value:,.2f} {wallet['currency']}", DIM))
#     print()
#
# divider()
# row("Celková hodnota investícií", f"{total_value:,.2f} {currency}")
