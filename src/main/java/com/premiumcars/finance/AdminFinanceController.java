package com.premiumcars.finance;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.time.LocalDate;
import java.util.List;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.premiumcars.common.BadRequestException;
import com.premiumcars.finance.FinanceDtos.Category;
import com.premiumcars.finance.FinanceDtos.CategoryRequest;
import com.premiumcars.finance.FinanceDtos.Entry;
import com.premiumcars.finance.FinanceDtos.EntryFile;
import com.premiumcars.finance.FinanceDtos.EntryPage;
import com.premiumcars.finance.FinanceDtos.EntryRequest;
import com.premiumcars.finance.FinanceDtos.OrderProfit;
import com.premiumcars.finance.FinanceDtos.Recurring;
import com.premiumcars.finance.FinanceDtos.RecurringRequest;
import com.premiumcars.finance.FinanceDtos.Summary;
import com.premiumcars.finance.FinanceFileService.FileContent;

/** "Приходи и разходи": the business's income and expenses, entered by hand (admin only). */
@RestController
@RequestMapping("/api/admin/finance")
public class AdminFinanceController {

    private final FinanceService service;
    private final FinanceFileService fileService;
    private final FinanceRecurringService recurringService;

    public AdminFinanceController(FinanceService service, FinanceFileService fileService,
                                  FinanceRecurringService recurringService) {
        this.service = service;
        this.fileService = fileService;
        this.recurringService = recurringService;
    }

    // ---------------------------------------------------------------- categories

    /** By kind, sort order and name; archived ones included. */
    @GetMapping("/categories")
    public List<Category> categories() {
        return service.categories();
    }

    @PostMapping("/categories")
    @ResponseStatus(HttpStatus.CREATED)
    public Category createCategory(@RequestBody CategoryRequest request) {
        return service.createCategory(request);
    }

    @PutMapping("/categories/{id}")
    public Category updateCategory(@PathVariable long id, @RequestBody CategoryRequest request) {
        return service.updateCategory(id, request);
    }

    /** 400 when entries or repeating items use it: archive it instead. */
    @DeleteMapping("/categories/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteCategory(@PathVariable long id) {
        service.deleteCategory(id);
    }

    // ---------------------------------------------------------------- entries

    /** Newest date first; {@code q}: description, the order's car title or customer; totals of the whole filter. */
    @GetMapping("/entries")
    public EntryPage entries(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                             LocalDate from,
                             @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                             LocalDate to,
                             @RequestParam(required = false) FinanceKind kind,
                             @RequestParam(required = false) Long categoryId,
                             @RequestParam(required = false) String q,
                             @RequestParam(defaultValue = "0") int page,
                             @RequestParam(defaultValue = "50") int size) {
        return service.entries(from, to, kind, categoryId, q, page, size);
    }

    /** Every entry (of the period, when given) as CSV for Excel: UTF-8 with a BOM, ";" separated. */
    @GetMapping("/entries.csv")
    public ResponseEntity<byte[]> entriesCsv(@RequestParam(required = false)
                                             @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                             @RequestParam(required = false)
                                             @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"finance.csv\"")
                .cacheControl(CacheControl.noStore().cachePrivate())
                .body(service.csv(from, to));
    }

    @PostMapping("/entries")
    @ResponseStatus(HttpStatus.CREATED)
    public Entry createEntry(@RequestBody EntryRequest request, Principal principal) {
        return service.createEntry(request, principal == null ? null : principal.getName());
    }

    @PutMapping("/entries/{id}")
    public Entry updateEntry(@PathVariable long id, @RequestBody EntryRequest request) {
        return service.updateEntry(id, request);
    }

    /** Deletes the entry with its files. */
    @DeleteMapping("/entries/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteEntry(@PathVariable long id) {
        fileService.deleteEntry(id);
    }

    /** Adds a file (multipart {@code file}: PDF, DOC, DOCX, JPEG, PNG or WEBP, up to 25 MB). */
    @PostMapping(path = "/entries/{id}/files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public EntryFile uploadFile(@PathVariable long id,
                                @RequestParam(name = "file", required = false) MultipartFile file,
                                Principal principal) {
        if (file == null || file.isEmpty()) {
            throw new BadRequestException("Choose a file");
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException e) {
            throw new BadRequestException("The upload could not be read");
        }
        return fileService.upload(id, file.getOriginalFilename(), bytes,
                principal == null ? null : principal.getName());
    }

    /** The file itself: inline, or as a download with {@code ?download=1}; never cached. */
    @GetMapping("/entries/{id}/files/{fileId}")
    public ResponseEntity<byte[]> file(@PathVariable long id, @PathVariable long fileId,
                                       @RequestParam(required = false) String download) {
        FileContent f = fileService.file(id, fileId);
        boolean attachment = download != null && !download.isBlank() && !download.equals("0")
                && !download.equalsIgnoreCase("false");
        String encoded = URLEncoder.encode(f.fileName(), StandardCharsets.UTF_8).replace("+", "%20");
        String fallback = f.fileName().replaceAll("[^\\x20-\\x7E]|[\"\\\\]", "_");
        String disposition = (attachment ? "attachment" : "inline") + "; filename=\"" + fallback
                + "\"; filename*=UTF-8''" + encoded;
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(f.contentType()))
                .contentLength(f.bytes().length)
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition)
                .cacheControl(CacheControl.noStore().cachePrivate())
                .body(f.bytes());
    }

    @DeleteMapping("/entries/{id}/files/{fileId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteFile(@PathVariable long id, @PathVariable long fileId) {
        fileService.deleteFile(id, fileId);
    }

    // ---------------------------------------------------------------- summary

    @GetMapping("/summary")
    public Summary summary(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                           @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return service.summary(from, to);
    }

    // ---------------------------------------------------------------- the orders' car profit

    /** The agreed orders, the newest contract first; {@code missing=true}: only those without an entry. */
    @GetMapping("/orders/profits")
    public List<OrderProfit> orderProfits(@RequestParam(defaultValue = "false") boolean missing) {
        return service.orderProfits(missing);
    }

    @GetMapping("/orders/{orderId}/profit")
    public OrderProfit orderProfit(@PathVariable long orderId) {
        return service.orderProfit(orderId);
    }

    // ---------------------------------------------------------------- repeating items

    @GetMapping("/recurring")
    public List<Recurring> recurring() {
        return recurringService.list();
    }

    /** Saving makes the entries already due (since the start date) at once. */
    @PostMapping("/recurring")
    @ResponseStatus(HttpStatus.CREATED)
    public Recurring createRecurring(@RequestBody RecurringRequest request, Principal principal) {
        return recurringService.create(request, principal == null ? null : principal.getName());
    }

    @PutMapping("/recurring/{id}")
    public Recurring updateRecurring(@PathVariable long id, @RequestBody RecurringRequest request) {
        return recurringService.update(id, request);
    }

    /** The entries it made stay. */
    @DeleteMapping("/recurring/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteRecurring(@PathVariable long id) {
        recurringService.delete(id);
    }
}
