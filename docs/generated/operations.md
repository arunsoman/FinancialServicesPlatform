
# Auto-generated — every @FspOperation declared in the trust planes (routed only if listed here).
| Operation id | Plane | Permission | Risk | Source |
| approval.open | backoffice | —(owner-scoped) | WRITE | `ApprovalController.java` |
| approval.open | engagement | —(owner-scoped) | WRITE | `ApprovalController.java` |
| approval.plugin.open | engagement | —(owner-scoped) | — | `PluginApprovalController.java` |
| approval.queue.read | backoffice | —(owner-scoped) | — | `ApprovalController.java` |
| approval.queue.read | engagement | —(owner-scoped) | — | `ApprovalController.java` |
| approval.read | backoffice | —(owner-scoped) | — | `ApprovalController.java` |
| approval.read | engagement | —(owner-scoped) | — | `ApprovalController.java` |
| approval.resolve.approve | backoffice | —(owner-scoped) | FOUR_EYES | `ApprovalController.java` |
| approval.resolve.approve | engagement | —(owner-scoped) | FOUR_EYES | `ApprovalController.java` |
| approval.resolve.reject | backoffice | —(owner-scoped) | FOUR_EYES | `ApprovalController.java` |
| approval.resolve.reject | engagement | —(owner-scoped) | FOUR_EYES | `ApprovalController.java` |
| audit.list | backoffice | —(owner-scoped) | — | `AuditController.java` |
| audit.list | engagement | —(owner-scoped) | — | `AuditController.java` |
| bank.account.create | backoffice | bank.account.create | FOUR_EYES | `BankAccountController.java` |
| bank.account.list | backoffice | bank.account.view | READ | `BankAccountController.java` |
| billing.invoices.confirm | backoffice | invoice.collect | — | `InvoiceController.java` |
| billing.invoices.counterparties | backoffice | invoice.create | — | `InvoiceController.java` |
| billing.invoices.create | backoffice | invoice.create | — | `InvoiceController.java` |
| billing.invoices.get | backoffice | invoice.view | — | `InvoiceController.java` |
| billing.invoices.issue | backoffice | invoice.create | — | `InvoiceController.java` |
| billing.invoices.list | backoffice | invoice.view | — | `InvoiceController.java` |
| billing.invoices.options | backoffice | invoice.pay | — | `InvoiceController.java` |
| billing.invoices.pay | backoffice | invoice.pay | — | `InvoiceController.java` |
| billing.invoices.summary | backoffice | invoice.view | — | `InvoiceController.java` |
| billing.invoices.void | backoffice | invoice.void | — | `InvoiceController.java` |
| customer.create | engagement | —(owner-scoped) | — | `CustomerController.java` |
| customer.get | engagement | —(owner-scoped) | — | `CustomerController.java` |
| customer.verification.record | engagement | —(owner-scoped) | — | `CustomerController.java` |
| journal.entry.approve | backoffice | je.approve | — | `JournalController.java` |
| journal.entry.check_status | backoffice | je.approve | — | `JournalController.java` |
| journal.entry.create | backoffice | je.create | — | `JournalController.java` |
| journal.entry.get | backoffice | je.view | READ | `JournalController.java` |
| journal.entry.post_intent | backoffice | je.post.immediate | — | `JournalController.java` |
| journal.entry.search | backoffice | je.view | READ | `JournalController.java` |
| journal.entry.submit | backoffice | je.create | — | `JournalController.java` |
| journal.entry.uncertain | backoffice | je.view | READ | `JournalController.java` |
| ledger.book.list | backoffice | gl.account.view | — | `LedgerController.java` |
| ledger.coa.ensure | backoffice | gl.account.create | — | `LedgerController.java` |
| ledger.coa.provision | backoffice | gl.account.create | WRITE | `LedgerController.java` |
| ledger.gl_account.balance | backoffice | gl.account.view | READ | `LedgerController.java` |
| ledger.gl_account.get | backoffice | gl.account.view | READ | `LedgerController.java` |
| ledger.gl_account.list | backoffice | gl.account.view | — | `LedgerController.java` |
| ledger.period.list | backoffice | gl.account.view | READ | `LedgerController.java` |
| notification.channels.read | engagement | notification.view | — | `NotificationController.java` |
| notification.channels.update | engagement | notification.view | WRITE | `NotificationController.java` |
| notification.dismiss | engagement | notification.view | WRITE | `NotificationController.java` |
| notification.list | engagement | notification.view | — | `NotificationController.java` |
| notification.push.config | engagement | notification.view | — | `NotificationController.java` |
| notification.push.subscribe | engagement | notification.view | WRITE | `NotificationController.java` |
| notification.push.unsubscribe | engagement | notification.view | WRITE | `NotificationController.java` |
| notification.read | engagement | notification.view | WRITE | `NotificationController.java` |
| notification.read-all | engagement | notification.view | WRITE | `NotificationController.java` |
| notification.snooze | engagement | notification.view | WRITE | `NotificationController.java` |
| notification.unread-count | engagement | notification.view | — | `NotificationController.java` |
| notification.wake | engagement | notification.view | WRITE | `NotificationController.java` |
| org.branch.create | engagement | —(owner-scoped) | — | `OrgUnitController.java` |
| org.branch.delete | engagement | —(owner-scoped) | — | `OrgUnitController.java` |
| org.branch.get | engagement | —(owner-scoped) | — | `OrgUnitController.java` |
| org.branch.list | engagement | —(owner-scoped) | READ | `OrgUnitController.java` |
| org.branch.update | engagement | —(owner-scoped) | — | `OrgUnitController.java` |
| org.department.list | engagement | —(owner-scoped) | READ | `OrgUnitController.java` |
| person.activation.resend | engagement | —(owner-scoped) | — | `CustomerController.java` |
| plugin.events.ack | engagement | —(owner-scoped) | — | `PluginEventsController.java` |
| plugin.events.read | engagement | —(owner-scoped) | — | `PluginEventsController.java` |
| plugin.install | engagement | —(owner-scoped) | — | `PluginInstallationController.java` |
| plugin.installation.effective | engagement | —(owner-scoped) | — | `PluginInstallationController.java` |
| plugin.installation.list | engagement | —(owner-scoped) | — | `PluginGovernanceController.java` |
| plugin.installation.manage | engagement | —(owner-scoped) | — | `PluginInstallationController.java` |
| plugin.installation.provisioning | engagement | —(owner-scoped) | — | `PluginProvisioningController.java` |
| plugin.installation.ready | engagement | —(owner-scoped) | — | `PluginInstallationController.java` |
| plugin.register | engagement | —(owner-scoped) | — | `PluginRegistryController.java` |
| plugin.resume | engagement | —(owner-scoped) | — | `PluginRegistryController.java` |
| plugin.suspend | engagement | —(owner-scoped) | — | `PluginRegistryController.java` |
| plugin.type.get | engagement | —(owner-scoped) | — | `PluginRegistryController.java` |
| plugin.type.list | engagement | —(owner-scoped) | — | `PluginGovernanceController.java` |
| rbac.menu.me | engagement | —(owner-scoped) | — | `RbacController.java` |
| rbac.permission.catalog | engagement | —(owner-scoped) | — | `RbacController.java` |
| rbac.permission.me | engagement | —(owner-scoped) | — | `RbacController.java` |
| recon.page | engagement | —(owner-scoped) | — | `ReconPageController.java` |
| role.create | engagement | —(owner-scoped) | — | `RoleAdminController.java` |
| role.delete | engagement | —(owner-scoped) | — | `RoleAdminController.java` |
| role.get | engagement | —(owner-scoped) | — | `RoleAdminController.java` |
| role.list | engagement | —(owner-scoped) | — | `RoleAdminController.java` |
| role.update | engagement | —(owner-scoped) | — | `RoleAdminController.java` |
| sku.order.cancel | backoffice | —(owner-scoped) | WRITE | `SkuOrderController.java` |
| sku.order.charge | backoffice | —(owner-scoped) | WRITE | `SkuOrderController.java` |
| sku.order.confirm | backoffice | —(owner-scoped) | WRITE | `SkuOrderController.java` |
| sku.order.history | backoffice | —(owner-scoped) | — | `SkuOrderController.java` |
| sku.order.mirror | backoffice | —(owner-scoped) | WRITE | `SkuOrderController.java` |
| sku.order.sync | backoffice | —(owner-scoped) | WRITE | `SkuOrderController.java` |
| sku.order.view | backoffice | —(owner-scoped) | — | `SkuOrderController.java` |
| tenant.act-as.current | engagement | —(owner-scoped) | — | `ActAsController.java` |
| tenant.act-as.end | engagement | —(owner-scoped) | — | `ActAsController.java` |
| tenant.act-as.start | engagement | —(owner-scoped) | — | `ActAsController.java` |
| tenant.child.create | engagement | —(owner-scoped) | — | `TenantChildrenController.java` |
| tenant.children.page | engagement | —(owner-scoped) | — | `TenantController.java` |
| tenant.children.read | engagement | —(owner-scoped) | — | `TenantController.java` |
| tenant.create.psp | engagement | —(owner-scoped) | — | `TenantController.java` |
| tenant.detail.read | engagement | —(owner-scoped) | — | `TenantController.java` |
| tenant.subtree.read | engagement | —(owner-scoped) | — | `TenantSubtreeController.java` |
| tenant.verification.record | engagement | —(owner-scoped) | — | `TenantVerificationController.java` |
| ui.backend.apis.read | engagement | —(owner-scoped) | READ | `UiHarnessController.java` |
| ui.layout.draft.read | engagement | —(owner-scoped) | READ | `UiHarnessController.java` |
| ui.layout.draft.save | engagement | —(owner-scoped) | FOUR_EYES | `UiHarnessController.java` |
| ui.layout.publish.submit | engagement | —(owner-scoped) | FOUR_EYES | `UiHarnessController.java` |
| ui.layout.published.read | engagement | —(owner-scoped) | READ | `UiHarnessController.java` |
| ui.menu.read | engagement | —(owner-scoped) | READ | `UiHarnessController.java` |
| ui.widget.list | engagement | —(owner-scoped) | READ | `UiHarnessController.java` |
| ui.widget.register | engagement | —(owner-scoped) | WRITE | `UiHarnessController.java` |
| user.activate | engagement | —(owner-scoped) | — | `UserAdminController.java` |
| user.activation.resend | engagement | —(owner-scoped) | — | `UserAdminController.java` |
| user.create | engagement | —(owner-scoped) | — | `UserAdminController.java` |
| user.deactivate | engagement | —(owner-scoped) | — | `UserAdminController.java` |
| user.get | engagement | —(owner-scoped) | — | `UserAdminController.java` |
| user.list | engagement | —(owner-scoped) | — | `UserAdminController.java` |
| user.password.reset.request | engagement | —(owner-scoped) | — | `UserAdminController.java` |
| user.remove | engagement | —(owner-scoped) | — | `UserAdminController.java` |
| user.role.options | engagement | —(owner-scoped) | — | `UserAdminController.java` |
| user.update | engagement | —(owner-scoped) | — | `UserAdminController.java` |
|---|---|---|---|---|

---

# Auto-generated — @EmiOperation operations in emi (routed via emi's /internal/ops/catalog desc).

| Operation id | Permission | Risk | Source |
|---|---|---|---|
| emi.wallet.open | —(owner-scoped) | WRITE | `WalletController.java` |
| emi.wallet.mine | —(owner-scoped) | — | `WalletController.java` |
| emi.wallet.view | —(owner-scoped) | — | `WalletController.java` |
| emi.wallet.redeem | —(owner-scoped) | WRITE | `WalletController.java` |
| emi.bill.pay | —(owner-scoped) | WRITE | `WalletController.java` |
| emi.bill.history | —(owner-scoped) | — | `WalletController.java` |
| emi.bill.view | —(owner-scoped) | — | `WalletController.java` |
| emi.bill.refresh | —(owner-scoped) | — | `WalletController.java` |
| emi.bill.cancel | —(owner-scoped) | WRITE | `WalletController.java` |
| emi.order.charge | —(owner-scoped) | WRITE | `WalletController.java` |
| emi.order.confirm | —(owner-scoped) | WRITE | `WalletController.java` |
| emi.order.cancel | —(owner-scoped) | WRITE | `WalletController.java` |
| emi.order.view | —(owner-scoped) | — | `WalletController.java` |
| emi.order.history | —(owner-scoped) | — | `WalletController.java` |
