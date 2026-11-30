package com.qualityos.product.service;

import com.qualityos.common.archive.ArchiveGuard;
import com.qualityos.common.attachment.AttachmentPolicy;
import com.qualityos.common.audit.AuditService;
import com.qualityos.common.exception.BusinessRuleException;
import com.qualityos.common.exception.ConflictException;
import com.qualityos.common.exception.ResourceNotFoundException;
import com.qualityos.common.persistence.Searches;
import com.qualityos.common.response.PageResponse;
import com.qualityos.common.security.Permissions;
import com.qualityos.material.dto.MaterialDtos.MaterialReference;
import com.qualityos.material.dto.MaterialDtos.SaveSpecificationRequest;
import com.qualityos.material.dto.MaterialDtos.SpecificationResponse;
import com.qualityos.material.service.MaterialService;
import com.qualityos.product.dto.ProductDtos;
import com.qualityos.product.dto.ProductDtos.AddMaterialRequest;
import com.qualityos.product.dto.ProductDtos.AddRevisionRequest;
import com.qualityos.product.dto.ProductDtos.BillOfMaterialResponse;
import com.qualityos.product.dto.ProductDtos.ProductDetail;
import com.qualityos.product.dto.ProductDtos.ProductReference;
import com.qualityos.product.dto.ProductDtos.ProductResponse;
import com.qualityos.product.dto.ProductDtos.RevisionResponse;
import com.qualityos.product.dto.ProductDtos.SaveProductRequest;
import com.qualityos.product.entity.Product;
import com.qualityos.product.entity.ProductMaterial;
import com.qualityos.product.entity.ProductRevision;
import com.qualityos.product.entity.ProductSpecification;
import com.qualityos.product.mapper.ProductMapper;
import com.qualityos.product.repository.ProductMaterialRepository;
import com.qualityos.product.repository.ProductRepository;
import com.qualityos.product.repository.ProductRevisionRepository;
import com.qualityos.product.repository.ProductSpecificationRepository;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Collection;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProductService implements AttachmentPolicy {

    private static final String INITIAL_REVISION = "A";

    private final ProductRepository products;
    private final ProductRevisionRepository revisions;
    private final ProductSpecificationRepository specifications;
    private final ProductMaterialRepository productMaterials;
    private final MaterialService materials;
    private final ProductMapper mapper;
    private final AuditService audit;
    private final List<ArchiveGuard> archiveGuards;
    private final com.qualityos.organization.service.OrganizationClock clock;
    private final com.qualityos.material.service.UnitChangeGuard unitGuard;

    ProductService(
            ProductRepository products,
            ProductRevisionRepository revisions,
            ProductSpecificationRepository specifications,
            ProductMaterialRepository productMaterials,
            MaterialService materials,
            ProductMapper mapper,
            AuditService audit,
            List<ArchiveGuard> archiveGuards,
            com.qualityos.organization.service.OrganizationClock clock,
            com.qualityos.material.service.UnitChangeGuard unitGuard) {
        this.clock = clock;
        this.unitGuard = unitGuard;
        this.products = products;
        this.revisions = revisions;
        this.specifications = specifications;
        this.productMaterials = productMaterials;
        this.materials = materials;
        this.mapper = mapper;
        this.audit = audit;
        this.archiveGuards = archiveGuards;
    }

    @Transactional(readOnly = true)
    public PageResponse<ProductResponse> list(String search, Product.Type type, boolean archived, Pageable pageable) {
        Specification<Product> filter = Specification.<Product>where(Searches.archived(archived))
                .and(Searches.contains(search, "code", "name"))
                .and(Searches.equalTo("productType", type));
        return PageResponse.from(products.findAll(filter, pageable), mapper::toResponse);
    }

    @Transactional(readOnly = true)
    public ProductDetail get(UUID id) {
        Product product = load(id);
        List<ProductMaterial> mappings = productMaterials.findByProductId(id);
        Map<UUID, MaterialReference> referenced =
                materials.references(mappings.stream().map(ProductMaterial::getMaterialId).toList());
        return new ProductDetail(
                mapper.toResponse(product),
                revisions.findByProductIdOrderByCreatedAtDesc(id).stream().map(mapper::toResponse).toList(),
                specifications.findByProductIdOrderBySortOrderAscNameAsc(id).stream().map(mapper::toResponse).toList(),
                mappings.stream().map(mapping -> toResponse(mapping, referenced.get(mapping.getMaterialId()))).toList());
    }

    @Transactional
    public ProductResponse create(SaveProductRequest request) {
        String code = request.code().trim();
        if (products.existsByCodeIgnoreCase(code)) {
            throw new ConflictException("A product with this code already exists.");
        }
        Product product = new Product(code);
        apply(product, request);
        products.saveAndFlush(product);
        revisions.save(new ProductRevision(product.getId(), INITIAL_REVISION, "Initial revision", clock.today()));
        var created = mapper.toResponse(product);
        audit.record("PRODUCT_CREATED", "Product", product.getId(), null, audit.state(created));
        return created;
    }

    @Transactional
    public ProductResponse update(UUID id, SaveProductRequest request) {
        Product product = load(id);
        var before = audit.state(mapper.toResponse(product));
        product.requireVersion(request.version());
        unitGuard.requireProductUnitFree(product.getCode(),
                product.getUomId() == null ? null : materials.unitCode(product.getUomId()), id,
                product.getUomId(), request.uomId());
        apply(product, request);
        products.saveAndFlush(product);
        audit.recordChange("PRODUCT_UPDATED", "Product", id, before, audit.state(mapper.toResponse(product)));
        return mapper.toResponse(product);
    }

    @Transactional
    public void archive(UUID id) {
        Product product = load(id);
        ArchiveGuard.check(archiveGuards, ArchiveGuard.Kind.PRODUCT, id, "product");
        product.setArchivedAt(Instant.now());
        audit.record("PRODUCT_ARCHIVED", "Product", id);
    }

    /** Brings an archived product back into lists and pickers. */
    @Transactional
    public void restore(UUID id) {
        var restored = load(id);
        if (restored.getArchivedAt() == null) {
            throw new BusinessRuleException("This product is not archived.");
        }
        restored.setArchivedAt(null);
        audit.record("PRODUCT_RESTORED", "Product", id);
    }

    @Transactional
    public RevisionResponse addRevision(UUID id, AddRevisionRequest request) {
        Product product = load(id);
        String revision = request.revision().trim();
        if (revisions.existsByProductIdAndRevision(id, revision)) {
            throw new ConflictException("This revision already exists.");
        }
        ProductRevision saved = revisions.save(
                new ProductRevision(id, revision, request.changeNote(), request.effectiveFrom()));
        String previous = product.getCurrentRevision();
        product.setCurrentRevision(revision);
        audit.record("PRODUCT_REVISED", "Product", id, Map.of("revision", previous), Map.of("revision", revision));
        return mapper.toResponse(saved);
    }

    @Transactional
    public SpecificationResponse addSpecification(UUID id, SaveSpecificationRequest request) {
        load(id);
        materials.requireValid(request);
        int nextOrder = specifications.findByProductIdOrderBySortOrderAscNameAsc(id).size();
        ProductSpecification specification = specifications.save(new ProductSpecification(
                id, request.name().trim(), request.nominalValue(), request.minValue(), request.maxValue(),
                request.textValue(), request.uomId(), request.notes(), nextOrder));
        audit.record("PRODUCT_SPECIFICATION_ADDED", "Product", id, null, audit.state(mapper.toResponse(specification)));
        return mapper.toResponse(specification);
    }

    @Transactional
    public void removeSpecification(UUID id, UUID specificationId) {
        ProductSpecification specification = specifications.findById(specificationId)
                .filter(found -> found.getProductId().equals(id))
                .orElseThrow(() -> new ResourceNotFoundException("Specification", specificationId));
        var before = audit.state(mapper.toResponse(specification));
        specifications.delete(specification);
        audit.record("PRODUCT_SPECIFICATION_REMOVED", "Product", id, before, null);
    }

    @Transactional
    public BillOfMaterialResponse addMaterial(UUID id, AddMaterialRequest request) {
        load(id);
        MaterialReference material = materials.requireActive(request.materialId());
        materials.requireUnit(request.uomId());
        requireSameKind(material, request.uomId());
        if (productMaterials.existsByProductIdAndMaterialId(id, request.materialId())) {
            throw new ConflictException("This material is already mapped to the product.");
        }
        ProductMaterial mapping = productMaterials.save(
                new ProductMaterial(id, request.materialId(), request.quantityPerUnit(), request.uomId()));
        audit.record("PRODUCT_MATERIAL_ADDED", "Product", id, null, Map.of("material", material.code(),
                "quantityPerUnit", request.quantityPerUnit().toPlainString()));
        return toResponse(mapping, material);
    }

    /** A material kept in kilograms is listed in a unit of weight, not of volume or count. */
    private void requireSameKind(MaterialReference material, UUID uomId) {
        try {
            materials.convert(java.math.BigDecimal.ONE, uomId, material.uomId(), material.id());
        } catch (com.qualityos.common.exception.BusinessRuleException e) {
            throw new com.qualityos.common.exception.BusinessRuleException(
                    "%s is kept in %s. %s".formatted(material.code(), materials.unitCode(material.uomId()),
                            e.getMessage()));
        }
    }

    @Transactional
    public void removeMaterial(UUID id, UUID mappingId) {
        ProductMaterial mapping = productMaterials.findById(mappingId)
                .filter(found -> found.getProductId().equals(id))
                .orElseThrow(() -> new ResourceNotFoundException("Material mapping", mappingId));
        productMaterials.delete(mapping);
        audit.record("PRODUCT_MATERIAL_REMOVED", "Product", id, Map.of("materialId", mapping.getMaterialId().toString(),
                "quantityPerUnit", mapping.getQuantityPerUnit().toPlainString()), null);
    }

    /** For other modules starting new work on a product. */
    @Transactional(readOnly = true)
    public ProductReference requireActive(UUID id) {
        Product product = load(id);
        if (product.getArchivedAt() != null) {
            throw new BusinessRuleException("Product %s is archived.".formatted(product.getCode()));
        }
        return new ProductReference(product.getId(), product.getCode(), product.getName(), product.getUomId());
    }

    /** Whether units of the product may have serial numbers: not what is weighed or poured, nor what is set to none. */
    @Transactional(readOnly = true)
    public boolean takesSerials(UUID id) {
        Product product = load(id);
        return product.getSerialTracking() != Product.SerialTracking.NEVER && counted(product.getUomId());
    }

    @Transactional(readOnly = true)
    public boolean counted(UUID uomId) {
        return materials.listUnits().stream().anyMatch(unit ->
                unit.id().equals(uomId) && "Count".equalsIgnoreCase(unit.dimension()));
    }

    @Transactional(readOnly = true)
    public ProductDtos.BatchRules batchRules(UUID id) {
        Product product = load(id);
        return new ProductDtos.BatchRules(product.getShelfLifeDays(), product.isExpiresWithContents(),
                product.getSerialTracking().name(), product.getYieldMinPercent(), product.getYieldMaxPercent());
    }

    @Transactional(readOnly = true)
    public void requireExists(UUID id) {
        load(id);
    }

    @Transactional(readOnly = true)
    public Map<UUID, ProductReference> references(Collection<UUID> ids) {
        return products.findAllById(ids).stream()
                .collect(Collectors.toMap(Product::getId, product -> new ProductReference(
                        product.getId(), product.getCode(), product.getName(), product.getUomId())));
    }

    /** Ids of products whose code or name contains the term. */
    @Transactional(readOnly = true)
    public List<UUID> idsMatching(String term) {
        return products.findAll(Searches.<Product>contains(term, "code", "name")).stream()
                .map(Product::getId)
                .toList();
    }

    @Override
    public String entityType() {
        return "PRODUCT";
    }

    @Override
    public String viewPermission() {
        return Permissions.PRODUCT_VIEW;
    }

    @Override
    public String managePermission() {
        return Permissions.PRODUCT_MANAGE;
    }

    @Override
    public boolean parentExists(UUID entityId) {
        return products.existsById(entityId);
    }

    private Product load(UUID id) {
        return products.findById(id).orElseThrow(() -> new ResourceNotFoundException("Product", id));
    }

    private void apply(Product product, SaveProductRequest request) {
        materials.requireUnit(request.uomId());
        materials.requireCategory(request.categoryId());
        product.setName(request.name().trim());
        product.setDescription(request.description());
        product.setProductType(parseType(request.productType()));
        product.setCategoryId(request.categoryId());
        product.setUomId(request.uomId());
        product.setShelfLifeDays(request.shelfLifeDays());
        Product.SerialTracking serials = request.serialTracking() == null ? Product.SerialTracking.ORGANISATION
                : request.serialTracking();
        if (serials == Product.SerialTracking.ALWAYS && !counted(request.uomId())) {
            throw new BusinessRuleException("Only a product counted in pieces can have serial numbers.");
        }
        product.setSerialTracking(serials);
        if ((request.yieldMinPercent() == null) != (request.yieldMaxPercent() == null)) {
            throw new BusinessRuleException("Give both the lowest and the highest expected yield, or neither.");
        }
        if (request.yieldMinPercent() != null && request.yieldMinPercent().compareTo(request.yieldMaxPercent()) > 0) {
            throw new BusinessRuleException("The lowest expected yield cannot be above the highest.");
        }
        product.setYieldMinPercent(request.yieldMinPercent());
        product.setYieldMaxPercent(request.yieldMaxPercent());
        product.setExpiresWithContents(Boolean.TRUE.equals(request.expiresWithContents()));
    }

    private static Product.Type parseType(String value) {
        try {
            return Product.Type.valueOf(value);
        } catch (IllegalArgumentException ex) {
            throw new BusinessRuleException("Product type must be FINISHED or SEMI_FINISHED.");
        }
    }

    private static BillOfMaterialResponse toResponse(ProductMaterial mapping, MaterialReference material) {
        return new BillOfMaterialResponse(
                mapping.getId(),
                mapping.getMaterialId(),
                material.code(),
                material.name(),
                mapping.getQuantityPerUnit(),
                mapping.getUomId());
    }
}
