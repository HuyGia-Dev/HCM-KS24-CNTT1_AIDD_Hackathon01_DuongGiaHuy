import { useEffect, useState } from "react";
import {
  changeQuantity,
  confirmOrder,
  createOrder,
  deliverOrder,
  fetchDailyReport,
  fetchHealth,
  fetchMenuItems,
  fetchOrderHistory,
  fetchOrders,
} from "./api/ordersApi";

const INITIAL_FORM = {
  menuItemId: "1",
  companyName: "",
  deliveryDate: "2026-12-18",
  quantity: "10",
};

const STATUS_LABELS = {
  PENDING: "Chờ xác nhận",
  CONFIRMED: "Đã xác nhận",
  DELIVERED: "Đã giao",
  CANCELLED: "Đã huỷ",
};

const money = (value) => `${Number(value || 0).toLocaleString("vi-VN")} VND`;

export default function App() {
  const [today, setToday] = useState("...");
  const [menuItems, setMenuItems] = useState([]);
  const [orders, setOrders] = useState([]);
  const [form, setForm] = useState(INITIAL_FORM);
  const [filters, setFilters] = useState({ status: "", date: "" });
  const [banner, setBanner] = useState(null);

  const [quantityModal, setQuantityModal] = useState(null);
  const [deliverModal, setDeliverModal] = useState(null);
  const [historyPanel, setHistoryPanel] = useState(null);

  const [reportDate, setReportDate] = useState("2026-12-15");
  const [report, setReport] = useState(null);

  async function refreshList(nextFilters = filters) {
    try {
      const [healthData, ordersData] = await Promise.all([fetchHealth(), fetchOrders(nextFilters)]);
      setToday(healthData.today);
      setOrders(ordersData.orders);
    } catch (err) {
      setBanner({ type: "err", text: err.message });
    }
  }

  async function loadReport(targetDate = reportDate) {
    try {
      const data = await fetchDailyReport(targetDate);
      setReport(data);
    } catch (err) {
      setReport(null);
      setBanner({ type: "err", text: err.message });
    }
  }

  useEffect(() => {
    refreshList();
    fetchMenuItems()
      .then((data) => setMenuItems(data.menuItems))
      .catch((err) => setBanner({ type: "err", text: err.message }));
    loadReport("2026-12-15");
  }, []);

  async function handleCreate(event) {
    event.preventDefault();
    try {
      const data = await createOrder({
        ...form,
        menuItemId: Number(form.menuItemId),
        quantity: Number(form.quantity),
      });
      setBanner({ type: "ok", text: `Đã tạo đơn #${data.order.id}` });
      setForm(INITIAL_FORM);
      await refreshList();
    } catch (err) {
      setBanner({ type: "err", text: err.message });
    }
  }

  function changeFilter(field, value) {
    const next = { ...filters, [field]: value };
    setFilters(next);
    refreshList(next);
  }

  function clearFilters() {
    const next = { status: "", date: "" };
    setFilters(next);
    refreshList(next);
  }

  async function handleConfirm(orderId) {
    try {
      const data = await confirmOrder(orderId);
      setBanner({ type: "ok", text: `Đã xác nhận đơn #${data.order.id}` });
      await refreshList();
    } catch (err) {
      setBanner({ type: "err", text: err.message });
    }
  }

  async function handleIncreaseQuantity(event) {
    event.preventDefault();
    if (!quantityModal) return;
    try {
      const data = await changeQuantity(quantityModal.orderId, Number(quantityModal.newQuantity));
      setBanner({
        type: "ok",
        text: `Đã tăng suất đơn #${data.order.id} lên ${data.order.quantity} suất (phí lần này: ${money(data.fee)})`,
      });
      setHistoryPanel({ order: data.order, history: data.history });
      setQuantityModal(null);
      await refreshList();
    } catch (err) {
      setBanner({ type: "err", text: err.message });
    }
  }

  async function handleDeliver(event) {
    event.preventDefault();
    if (!deliverModal) return;
    try {
      const rawLate = deliverModal.lateMinutes.trim();
      const lateMinutes = rawLate === "" ? 0 : Number(rawLate);
      const data = await deliverOrder(deliverModal.orderId, lateMinutes);
      setBanner({
        type: "ok",
        text: `Đã giao đơn #${data.order.id} · Tổng tiền: ${money(data.order.totalAmount)}`,
      });
      setDeliverModal(null);
      await refreshList();
      if (reportDate === data.order.deliveryDate) {
        await loadReport(reportDate);
      }
    } catch (err) {
      setBanner({ type: "err", text: err.message });
    }
  }

  async function handleViewHistory(orderId) {
    try {
      const data = await fetchOrderHistory(orderId);
      setHistoryPanel(data);
    } catch (err) {
      setBanner({ type: "err", text: err.message });
    }
  }

  return (
    <div>
      <h1>CateringBox</h1>
      <div className="meta">Đặt suất ăn cho công ty · Ngày hệ thống: {today}</div>

      {banner && <div className={`banner ${banner.type}`}>{banner.text}</div>}

      <div className="card">
        <h3>Tạo đơn suất ăn</h3>
        <form className="form-grid" onSubmit={handleCreate}>
          <select value={form.menuItemId} onChange={(e) => setForm({ ...form, menuItemId: e.target.value })}>
            {menuItems.map((item) => (
              <option key={item.id} value={item.id}>
                {item.name} ({money(item.unitPrice)}/suất, {item.dailyLimit} suất/ngày)
              </option>
            ))}
          </select>
          <input
            placeholder="Tên công ty"
            value={form.companyName}
            onChange={(e) => setForm({ ...form, companyName: e.target.value })}
          />
          <span />
          <label>
            Ngày giao{" "}
            <input
              type="date"
              value={form.deliveryDate}
              onChange={(e) => setForm({ ...form, deliveryDate: e.target.value })}
            />
          </label>
          <label>
            Số suất{" "}
            <input
              type="number"
              min="5"
              value={form.quantity}
              onChange={(e) => setForm({ ...form, quantity: e.target.value })}
            />
          </label>
          <button type="submit">Tạo đơn</button>
        </form>
      </div>

      <div className="card">
        <h3>Báo cáo theo ngày giao</h3>
        <div className="filter-row">
          <input type="date" value={reportDate} onChange={(e) => setReportDate(e.target.value)} />
          <button type="button" onClick={() => loadReport(reportDate)}>
            Xem báo cáo
          </button>
        </div>
        {report && (
          <div className="report-grid">
            <div className="report-stat">
              <div className="stat-label">Ngày giao</div>
              <div className="stat-value">{report.date}</div>
            </div>
            <div className="report-stat">
              <div className="stat-label">Số đơn đã giao</div>
              <div className="stat-value">{report.deliveredOrders}</div>
            </div>
            <div className="report-stat">
              <div className="stat-label">Tổng số suất đã giao</div>
              <div className="stat-value">{report.deliveredBoxes}</div>
            </div>
            <div className="report-stat">
              <div className="stat-label">Tỷ lệ lấp đầy</div>
              <div className="stat-value">
                {report.occupancyRate}% ({report.deliveredBoxes}/{report.totalDailyLimit})
              </div>
            </div>
            <div className="report-stat">
              <div className="stat-label">Doanh thu</div>
              <div className="stat-value">{money(report.revenue)}</div>
            </div>
          </div>
        )}
      </div>

      {quantityModal && (
        <div className="card action-panel">
          <h3>
            Tăng suất đơn #{quantityModal.orderId} (hiện tại: {quantityModal.currentQuantity} suất, đã tăng{" "}
            {quantityModal.modifyCount}/2 lần)
          </h3>
          <form className="inline-form" onSubmit={handleIncreaseQuantity}>
            <label>
              Số suất mới{" "}
              <input
                type="number"
                min={quantityModal.currentQuantity + 1}
                value={quantityModal.newQuantity}
                onChange={(e) => setQuantityModal({ ...quantityModal, newQuantity: e.target.value })}
              />
            </label>
            <button type="submit">Lưu tăng suất</button>
            <button type="button" className="secondary" onClick={() => setQuantityModal(null)}>
              Huỷ
            </button>
          </form>
        </div>
      )}

      {deliverModal && (
        <div className="card action-panel">
          <h3>Giao đơn #{deliverModal.orderId}</h3>
          <form className="inline-form" onSubmit={handleDeliver}>
            <label>
              Số phút giao trễ{" "}
              <input
                type="number"
                min="0"
                value={deliverModal.lateMinutes}
                onChange={(e) => setDeliverModal({ ...deliverModal, lateMinutes: e.target.value })}
              />
            </label>
            <button type="submit">Xác nhận giao đơn</button>
            <button type="button" className="secondary" onClick={() => setDeliverModal(null)}>
              Huỷ
            </button>
          </form>
        </div>
      )}

      {historyPanel && (
        <div className="card action-panel">
          <div className="panel-header">
            <h3>
              Lịch sử tăng suất đơn #{historyPanel.order.id} ({historyPanel.order.companyName})
            </h3>
            <button type="button" className="secondary" onClick={() => setHistoryPanel(null)}>
              Đóng
            </button>
          </div>
          {historyPanel.history.length === 0 ? (
            <div className="muted">Chưa có bản ghi tăng suất trong lịch sử cho đơn này.</div>
          ) : (
            <table>
              <thead>
                <tr>
                  <th>#</th>
                  <th>Số suất cũ</th>
                  <th>Số suất mới</th>
                  <th>Số suất thêm</th>
                  <th>Phí tăng suất</th>
                  <th>Ngày thực hiện</th>
                </tr>
              </thead>
              <tbody>
                {historyPanel.history.map((log, idx) => (
                  <tr key={log.id}>
                    <td>{idx + 1}</td>
                    <td>{log.oldQuantity}</td>
                    <td>{log.newQuantity}</td>
                    <td>+{log.addedBoxes}</td>
                    <td>{money(log.fee)}</td>
                    <td>{log.changedDate}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </div>
      )}

      <div className="card">
        <div className="filter-row">
          <select value={filters.status} onChange={(e) => changeFilter("status", e.target.value)}>
            <option value="">Tất cả trạng thái</option>
            {Object.entries(STATUS_LABELS).map(([value, label]) => (
              <option key={value} value={value}>
                {label}
              </option>
            ))}
          </select>
          <input
            type="date"
            aria-label="Lọc theo ngày giao"
            value={filters.date}
            onChange={(e) => changeFilter("date", e.target.value)}
          />
          {(filters.status || filters.date) && (
            <button type="button" className="secondary" onClick={clearFilters}>
              Xoá lọc
            </button>
          )}
        </div>
        <div className="table-wrap">
          <table>
            <thead>
              <tr>
                <th>ID</th>
                <th>Món</th>
                <th>Công ty</th>
                <th>Ngày giao</th>
                <th>Số suất</th>
                <th>Tiền suất + tăng suất</th>
                <th>Chi tiết thanh toán</th>
                <th>Trạng thái</th>
                <th>Thao tác</th>
              </tr>
            </thead>
            <tbody>
              {orders.map((order) => (
                <tr key={order.id}>
                  <td>{order.id}</td>
                  <td>{order.menuItem?.name}</td>
                  <td>{order.companyName}</td>
                  <td>{order.deliveryDate}</td>
                  <td>
                    {order.quantity}
                    {order.modifyCount > 0 && <div className="sub-text">Tăng {order.modifyCount}/2 lần</div>}
                  </td>
                  <td>{money(order.baseAmount + order.addedAmount)}</td>
                  <td>
                    {order.status === "DELIVERED" ? (
                      <div className="sub-text">
                        <div>DV: {money(order.serviceFee)}</div>
                        <div>VAT: {money(order.vatAmount)}</div>
                        <div>
                          <strong>Tổng: {money(order.totalAmount)}</strong>
                        </div>
                        {order.lateMinutes > 0 && <div>Trễ: {order.lateMinutes} phút</div>}
                      </div>
                    ) : (
                      "—"
                    )}
                  </td>
                  <td>{STATUS_LABELS[order.status] || order.status}</td>
                  <td>
                    <div className="actions-cell">
                      {order.status === "PENDING" && (
                        <button type="button" onClick={() => handleConfirm(order.id)}>
                          Xác nhận
                        </button>
                      )}
                      {(order.status === "PENDING" || order.status === "CONFIRMED") && (
                        <button
                          type="button"
                          className="secondary"
                          onClick={() =>
                            setQuantityModal({
                              orderId: order.id,
                              currentQuantity: order.quantity,
                              modifyCount: order.modifyCount,
                              newQuantity: String(order.quantity + 5),
                            })
                          }
                        >
                          Tăng suất
                        </button>
                      )}
                      {order.status === "CONFIRMED" && (
                        <button
                          type="button"
                          onClick={() =>
                            setDeliverModal({
                              orderId: order.id,
                              lateMinutes: "0",
                            })
                          }
                        >
                          Giao đơn
                        </button>
                      )}
                      <button type="button" className="secondary" onClick={() => handleViewHistory(order.id)}>
                        Lịch sử
                      </button>
                    </div>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </div>
    </div>
  );
}
